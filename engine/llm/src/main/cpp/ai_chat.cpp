#include <algorithm>
#include <android/log.h>
#include <jni.h>
#include <map>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstring>
#include <fcntl.h>
#include <iomanip>
#include <sstream>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <sampling.h>

#include "logging.h"
#include "chat.h"
#include "common.h"
#include "llama.h"

template<class T>
static std::string join(const std::vector<T> &values, const std::string &delim) {
    std::ostringstream str;
    for (size_t i = 0; i < values.size(); i++) {
        str << values[i];
        if (i < values.size() - 1) { str << delim; }
    }
    return str.str();
}

/**
 * LLama resources: context, model, batch and sampler
 */
constexpr int   N_THREADS_MIN           = 2;
constexpr int   N_THREADS_MAX           = 4;
constexpr int   N_THREADS_HEADROOM      = 2;

constexpr int   DEFAULT_CONTEXT_SIZE    = 8192;
constexpr int   OVERFLOW_HEADROOM       = 4;
constexpr int   BATCH_SIZE              = 512;
constexpr float DEFAULT_SAMPLER_TEMP    = 0.3f;

static llama_model                      * g_model;
static llama_context                    * g_context;
static common_batch                       g_batch;
static common_chat_templates_ptr          g_chat_templates;
static common_sampler                   * g_sampler;

static int                                g_n_ctx   = DEFAULT_CONTEXT_SIZE;
static int                                g_n_batch = BATCH_SIZE;
static float                              g_temp    = DEFAULT_SAMPLER_TEMP;
static float                              g_top_p   = 0.95f;
static int                                g_top_k   = 40;
static float                              g_repeat_penalty = 1.0f;
static std::string                        g_grammar_str;
static std::vector<uint8_t>               g_saved_sys_state;
static llama_pos                          g_saved_sys_pos = 0;
static std::vector<common_chat_msg>       g_saved_chat_msgs;

struct ChatTurnSpan {
    llama_pos start_pos = 0;
    llama_pos end_pos = 0;
    size_t msg_start = 0;
    size_t msg_end = 0;
};

// Stop reasons reported back to Kotlin after a chat turn:
// 0 = none/running, 1 = EOG, 2 = MAX_TOKENS, 3 = CONTEXT_FULL, 4 = ERROR
static std::vector<ChatTurnSpan>          g_chat_turns;
static llama_pos                          g_active_turn_start_pos = 0;
static size_t                             g_active_turn_msg_start = 0;
static bool                               g_active_turn_open = false;
static bool                               g_last_context_shifted = false;
static int                                g_last_stop_reason = 0;
static int64_t                            g_last_prefill_ms = 0;
static int                                g_last_generated_tokens = 0;

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_init(JNIEnv *env, jobject /*unused*/, jstring nativeLibDir) {
    // Set llama log handler to Android
    llama_log_set(aichat_android_log_callback, nullptr);

#ifdef GGML_BACKEND_DL
    // Loading all CPU backend variants
    const auto *path_to_backend = env->GetStringUTFChars(nativeLibDir, 0);
    LOGi("Loading backends from %s", path_to_backend);
    ggml_backend_load_all_from_path(path_to_backend);
    env->ReleaseStringUTFChars(nativeLibDir, path_to_backend);
#else
    (void) env;
    (void) nativeLibDir;
#endif

    // Initialize backends
    llama_backend_init();
    LOGi("Backend initiated; Log handler set.");
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_loadWithOptions(
        JNIEnv *env,
        jobject,
        jstring jmodel_path,
        jboolean use_extra_bufts
) {
    if (ggml_backend_reg_count() == 0) {
        LOGe("%s: No GGML backends registered! Ensure native libs are extracted.", __func__);
        return 2;
    }

    llama_model_params model_params = llama_model_default_params();
    model_params.use_extra_bufts = static_cast<bool>(use_extra_bufts);

    const auto *model_path = env->GetStringUTFChars(jmodel_path, 0);
    LOGd("%s: Loading model (use_extra_bufts=%d) from: \n%s\n",
         __func__, (int) model_params.use_extra_bufts, model_path);

    auto *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jmodel_path, model_path);
    if (!model) {
        return 1;
    }
    g_model = model;
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_load(JNIEnv *env, jobject thiz, jstring jmodel_path) {
    return Java_com_arm_aichat_internal_InferenceEngineImpl_loadWithOptions(env, thiz, jmodel_path, JNI_TRUE);
}

static llama_context *init_context(
        llama_model *model,
        const int n_ctx = DEFAULT_CONTEXT_SIZE,
        const int n_batch = BATCH_SIZE
) {
    if (!model) {
        LOGe("%s: model cannot be null", __func__);
        return nullptr;
    }

    // Multi-threading setup
    const int n_threads = std::max(N_THREADS_MIN, std::min(N_THREADS_MAX,
                                                     (int) sysconf(_SC_NPROCESSORS_ONLN) -
                                                     N_THREADS_HEADROOM));
    LOGi("%s: Using %d threads (n_ctx=%d, n_batch=%d)", __func__, n_threads, n_ctx, n_batch);

    // Context parameters setup
    llama_context_params ctx_params = llama_context_default_params();
    const int trained_context_size = llama_model_n_ctx_train(model);
    if (n_ctx > trained_context_size) {
        LOGw("%s: Model was trained with only %d context size! Enforcing %d context size...",
             __func__, trained_context_size, n_ctx);
    }
    ctx_params.n_ctx = n_ctx;
    ctx_params.n_batch = n_batch;
    ctx_params.n_ubatch = n_batch;
    ctx_params.n_threads = n_threads;
    ctx_params.n_threads_batch = n_threads;
    auto *context = llama_init_from_model(g_model, ctx_params);
    if (context == nullptr) {
        LOGe("%s: llama_init_from_model() returned null)", __func__);
    }
    return context;
}

static common_sampler *new_sampler(
        float temp,
        const std::string &grammar_str = "",
        float top_p = 0.95f,
        int top_k = 40,
        float repeat_penalty = 1.0f
) {
    try {
        common_params_sampling sparams;
        sparams.temp = temp;
        sparams.top_p = top_p;
        sparams.top_k = top_k;
        sparams.penalty_repeat = repeat_penalty;
        if (!grammar_str.empty()) {
            sparams.grammar = common_grammar(COMMON_GRAMMAR_TYPE_USER, grammar_str);
        }
        return common_sampler_init(g_model, sparams);
    } catch (const std::exception &e) {
        LOGe("%s: failed to initialize sampler/grammar: %s", __func__, e.what());
        return nullptr;
    }
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_prepare(JNIEnv * /*env*/, jobject /*unused*/) {
    g_n_ctx = DEFAULT_CONTEXT_SIZE;
    g_n_batch = BATCH_SIZE;
    g_temp = DEFAULT_SAMPLER_TEMP;
    g_top_p = 0.95f;
    g_top_k = 40;
    g_repeat_penalty = 1.0f;
    g_grammar_str.clear();
    auto *context = init_context(g_model, g_n_ctx, g_n_batch);
    if (!context) { return 1; }
    g_context = context;
    g_batch = common_batch(context);
    g_chat_templates = common_chat_templates_init(g_model, "");
    g_sampler = new_sampler(g_temp, g_grammar_str, g_top_p, g_top_k, g_repeat_penalty);
    return g_sampler ? 0 : 2;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_prepareWithSampling(
        JNIEnv *env,
        jobject /*unused*/,
        jint n_ctx,
        jint n_batch,
        jfloat temp,
        jfloat top_p,
        jint top_k,
        jfloat repeat_penalty,
        jstring jgrammar
) {
    if (g_model == nullptr) { return 1; }
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_batch = common_batch();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }

    g_n_ctx = n_ctx > 0 ? static_cast<int>(n_ctx) : DEFAULT_CONTEXT_SIZE;
    g_n_batch = n_batch > 0 ? static_cast<int>(n_batch) : BATCH_SIZE;
    g_temp = static_cast<float>(temp);
    g_top_p = static_cast<float>(top_p);
    g_top_k = static_cast<int>(top_k);
    g_repeat_penalty = static_cast<float>(repeat_penalty);
    if (jgrammar != nullptr) {
        const char *gstr = env->GetStringUTFChars(jgrammar, nullptr);
        g_grammar_str = gstr ? std::string(gstr) : "";
        if (gstr != nullptr) env->ReleaseStringUTFChars(jgrammar, gstr);
    } else {
        g_grammar_str.clear();
    }

    auto *context = init_context(g_model, g_n_ctx, g_n_batch);
    if (!context) { return 2; }
    g_context = context;
    g_batch = common_batch(context);
    if (!g_chat_templates) {
        g_chat_templates = common_chat_templates_init(g_model, "");
    }
    g_sampler = new_sampler(g_temp, g_grammar_str, g_top_p, g_top_k, g_repeat_penalty);
    if (!g_sampler) {
        g_batch = common_batch();
        llama_free(g_context);
        g_context = nullptr;
        return 3;
    }
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_prepareWithConfig(
        JNIEnv *env,
        jobject thiz,
        jint n_ctx,
        jint n_batch,
        jfloat temp,
        jstring jgrammar
) {
    return Java_com_arm_aichat_internal_InferenceEngineImpl_prepareWithSampling(
            env, thiz, n_ctx, n_batch, temp, 0.95f, 40, 1.0f, jgrammar);
}

static std::string get_backend() {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        std::string name = ggml_backend_reg_name(reg);
        if (name != "CPU") {
            backends.push_back(ggml_backend_reg_name(reg));
        }
    }
    return backends.empty() ? "CPU" : join(backends, ",");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_systemInfo(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(llama_print_system_info());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_benchModel(JNIEnv *env, jobject /*unused*/, jint pp, jint tg,
                                                      jint pl, jint nr) {
    auto *context = init_context(g_model, pp);
    if (!context) {
        const auto *const err_msg = "Fail to init_context! Bench aborted.";
        LOGe(err_msg);
        return env->NewStringUTF(err_msg);
    }

    auto pp_avg = 0.0;
    auto tg_avg = 0.0;
    auto pp_std = 0.0;
    auto tg_std = 0.0;

    const uint32_t n_ctx = llama_n_ctx(context);
    LOGi("n_ctx = %d", n_ctx);

    int i, j;
    int nri;
    for (nri = 0; nri < nr; nri++) {
        LOGi("Benchmark prompt processing (pp = %d)", pp);

        common_batch batch(context);

        const int n_tokens = pp;
        for (i = 0; i < n_tokens; i++) {
            batch.add(0, i, 0, false);
        }

        batch.set_output(batch.size() - 1, true);
        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp_start = ggml_time_us();
        if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGe("llama_decode() failed during prompt processing");
        }
        const auto t_pp_end = ggml_time_us();

        // bench text generation

        LOGi("Benchmark text generation (tg = %d)", tg);

        llama_memory_clear(llama_get_memory(context), false);
        const auto t_tg_start = ggml_time_us();
        for (i = 0; i < tg; i++) {
            batch.clear();
            for (j = 0; j < pl; j++) {
                batch.add(0, i, j, true);
            }

            if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                LOGe("llama_decode() failed during text generation");
            }
        }
        const auto t_tg_end = ggml_time_us();

        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
        const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

        const auto speed_pp = double(pp) / t_pp;
        const auto speed_tg = double(pl * tg) / t_tg;

        pp_avg += speed_pp;
        tg_avg += speed_tg;

        pp_std += speed_pp * speed_pp;
        tg_std += speed_tg * speed_tg;

        LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
    }

    llama_free(context);

    pp_avg /= double(nr);
    tg_avg /= double(nr);

    if (nr > 1) {
        pp_std = sqrt(pp_std / double(nr - 1) - pp_avg * pp_avg * double(nr) / double(nr - 1));
        tg_std = sqrt(tg_std / double(nr - 1) - tg_avg * tg_avg * double(nr) / double(nr - 1));
    } else {
        pp_std = 0;
        tg_std = 0;
    }

    char model_desc[128];
    llama_model_desc(g_model, model_desc, sizeof(model_desc));

    const auto model_size = double(llama_model_size(g_model)) / 1024.0 / 1024.0 / 1024.0;
    const auto model_n_params = double(llama_model_n_params(g_model)) / 1e9;

    const auto backend = get_backend();
    std::stringstream result;
    result << std::setprecision(3);
    result << "| model | size | params | backend | test | t/s |\n";
    result << "| --- | --- | --- | --- | --- | --- |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | pp " << pp << " | " << pp_avg << " ± " << pp_std << " |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | tg " << tg << " | " << tg_avg << " ± " << tg_std << " |\n";
    return env->NewStringUTF(result.str().c_str());
}

constexpr const char *ROLE_SYSTEM       = "system";
constexpr const char *ROLE_USER         = "user";
constexpr const char *ROLE_ASSISTANT    = "assistant";

static std::vector<common_chat_msg> chat_msgs;
static llama_pos system_prompt_position;
static llama_pos current_position;

static void reset_long_term_states(const bool clear_kv_cache = true) {
    chat_msgs.clear();
    g_chat_turns.clear();
    g_active_turn_open = false;
    g_active_turn_start_pos = 0;
    g_active_turn_msg_start = 0;
    g_last_context_shifted = false;
    g_last_stop_reason = 0;
    g_last_prefill_ms = 0;
    g_last_generated_tokens = 0;
    system_prompt_position = 0;
    current_position = 0;

    if (clear_kv_cache && g_context != nullptr)
        llama_memory_clear(llama_get_memory(g_context), false);
}

static bool evict_oldest_turns_for_space(const int needed_tokens) {
    if (g_context == nullptr) return false;
    llama_memory_t mem = llama_get_memory(g_context);
    const int max_pos = g_n_ctx - OVERFLOW_HEADROOM;
    if (current_position + needed_tokens <= max_pos) {
        return true;
    }
    if (!llama_memory_can_shift(mem)) {
        LOGw("%s: KV shift not supported by active memory", __func__);
        return false;
    }
    while (current_position + needed_tokens > max_pos && !g_chat_turns.empty()) {
        const ChatTurnSpan oldest = g_chat_turns.front();
        const llama_pos n_discard = oldest.end_pos - oldest.start_pos;
        if (n_discard <= 0 || oldest.start_pos < system_prompt_position) {
            return false;
        }
        if (!llama_memory_seq_rm(mem, 0, oldest.start_pos, oldest.end_pos)) {
            LOGw("%s: llama_memory_seq_rm failed", __func__);
            return false;
        }
        llama_memory_seq_add(mem, 0, oldest.end_pos, current_position, -n_discard);
        current_position -= n_discard;
        g_chat_turns.erase(g_chat_turns.begin());
        for (auto &turn : g_chat_turns) {
            turn.start_pos -= n_discard;
            turn.end_pos -= n_discard;
        }
        const size_t remove_count = oldest.msg_end > oldest.msg_start
                ? oldest.msg_end - oldest.msg_start
                : 0;
        if (remove_count > 0 && oldest.msg_end <= chat_msgs.size()) {
            chat_msgs.erase(
                    chat_msgs.begin() + static_cast<long>(oldest.msg_start),
                    chat_msgs.begin() + static_cast<long>(oldest.msg_end));
            for (auto &turn : g_chat_turns) {
                turn.msg_start -= remove_count;
                turn.msg_end -= remove_count;
            }
        }
        g_last_context_shifted = true;
        LOGi("%s: Evicted oldest turn (%d tokens). New pos=%d", __func__, (int) n_discard, (int) current_position);
    }
    return current_position + needed_tokens <= max_pos;
}

static bool shift_context() {
    if (!g_chat_turns.empty()) {
        return evict_oldest_turns_for_space(64);
    }
    llama_memory_t mem = llama_get_memory(g_context);
    if (!llama_memory_can_shift(mem)) {
        return false;
    }
    const int n_discard = (current_position - system_prompt_position) / 2;
    if (n_discard <= 0) {
        return false;
    }
    if (!llama_memory_seq_rm(mem, 0, system_prompt_position, system_prompt_position + n_discard)) {
        return false;
    }
    llama_memory_seq_add(mem, 0, system_prompt_position + n_discard, current_position, -n_discard);
    current_position -= n_discard;
    g_last_context_shifted = true;
    LOGi("%s: Shifted %d tokens. pos=%d", __func__, n_discard, (int) current_position);
    return true;
}

static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    auto formatted = common_chat_format_single(
            g_chat_templates.get(), chat_msgs, new_msg, role == ROLE_USER, /* use_jinja */ false);
    chat_msgs.push_back(new_msg);
    // Privacy: never log prompt/reply text content.
    LOGd("%s: Formatted %s message (chars=%zu)", __func__, role.c_str(), formatted.size());
    return formatted;
}

static llama_pos stop_generation_position;
static std::string cached_token_chars;
static std::ostringstream assistant_ss;

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
}

static int decode_tokens_in_batches(
        llama_context *context,
        common_batch &batch,
        const llama_tokens &tokens,
        llama_pos &pos_cursor,
        const bool compute_last_logit = false) {
    LOGd("%s: Decode %d tokens starting at pos=%d", __func__, (int) tokens.size(), (int) pos_cursor);
    for (int i = 0; i < (int) tokens.size(); i += g_n_batch) {
        const int cur_batch_size = std::min((int) tokens.size() - i, g_n_batch);
        if (pos_cursor + cur_batch_size >= g_n_ctx - OVERFLOW_HEADROOM) {
            if (!evict_oldest_turns_for_space(cur_batch_size)) {
                LOGw("%s: Context full during prefill (pos=%d, batch=%d, n_ctx=%d)",
                     __func__, (int) pos_cursor, cur_batch_size, g_n_ctx);
                g_last_stop_reason = 3;
                return -10;
            }
        }

        batch.clear();
        for (int j = 0; j < cur_batch_size; j++) {
            const llama_token token_id = tokens[i + j];
            const llama_pos position = pos_cursor + j;
            const bool want_logit = compute_last_logit && (i + j == (int) tokens.size() - 1);
            batch.add(token_id, position, 0, want_logit);
        }

        const int decode_result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (decode_result) {
            LOGe("%s: llama_decode failed w/ %d", __func__, decode_result);
            g_last_stop_reason = 4;
            return 1;
        }
        pos_cursor += cur_batch_size;
    }
    return 0;
}

static void finalize_open_turn_if_needed() {
    if (!g_active_turn_open) return;
    const std::string partial = assistant_ss.str();
    if (!partial.empty() && common_chat_templates_was_explicit(g_chat_templates.get())) {
        common_chat_msg asst_msg;
        asst_msg.role = ROLE_ASSISTANT;
        asst_msg.content = partial;
        chat_msgs.push_back(asst_msg);
        // Append an EOS/EOG marker token into the KV cache so the next turn starts cleanly.
        const llama_vocab *vocab = llama_model_get_vocab(g_model);
        const llama_token eot = llama_vocab_eot(vocab) != LLAMA_TOKEN_NULL
                ? llama_vocab_eot(vocab)
                : llama_vocab_eos(vocab);
        if (eot != LLAMA_TOKEN_NULL && current_position < g_n_ctx - OVERFLOW_HEADROOM) {
            g_batch.clear();
            g_batch.add(eot, current_position, 0, false);
            if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) == 0) {
                current_position++;
            }
        }
    }
    if (current_position > g_active_turn_start_pos) {
        g_chat_turns.push_back(ChatTurnSpan{
            g_active_turn_start_pos,
            current_position,
            g_active_turn_msg_start,
            chat_msgs.size()
        });
    }
    g_active_turn_open = false;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processSystemPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt
) {
    reset_long_term_states();
    reset_short_term_states();

    const auto *system_prompt = env->GetStringUTFChars(jsystem_prompt, nullptr);
    std::string formatted_system_prompt(system_prompt ? system_prompt : "");
    if (system_prompt) env->ReleaseStringUTFChars(jsystem_prompt, system_prompt);
    LOGd("%s: System prompt received (chars=%zu)", __func__, formatted_system_prompt.size());

    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, formatted_system_prompt);
    }

    const auto system_tokens = common_tokenize(g_context, formatted_system_prompt,
                                               has_chat_template, has_chat_template);
    const int max_batch_size = g_n_ctx - OVERFLOW_HEADROOM;
    if ((int) system_tokens.size() > max_batch_size) {
        LOGe("%s: System prompt too long for context! %d tokens, max: %d",
             __func__, (int) system_tokens.size(), max_batch_size);
        return 1;
    }

    const auto t0 = std::chrono::steady_clock::now();
    if (decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }
    g_last_prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count();

    system_prompt_position = current_position;
    LOGi("%s: System prompt prefilled (tokens=%d, prefill_ms=%lld)",
         __func__, (int) system_prompt_position, (long long) g_last_prefill_ms);
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processUserPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jint n_predict
) {
    finalize_open_turn_if_needed();
    reset_short_term_states();
    g_last_context_shifted = false;
    g_last_stop_reason = 0;
    g_last_generated_tokens = 0;

    const auto *const user_prompt = env->GetStringUTFChars(juser_prompt, nullptr);
    std::string formatted_user_prompt(user_prompt ? user_prompt : "");
    if (user_prompt) env->ReleaseStringUTFChars(juser_prompt, user_prompt);
    // Privacy: never log prompt content.
    LOGd("%s: User prompt received (chars=%zu)", __func__, formatted_user_prompt.size());

    const size_t msg_start = chat_msgs.size();
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, formatted_user_prompt);
    }

    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    const int max_available = g_n_ctx - system_prompt_position - OVERFLOW_HEADROOM - 16;
    if (max_available <= 0 || (int) user_tokens.size() > max_available) {
        // Drop the user message we just pushed so state stays clean.
        if (chat_msgs.size() > msg_start) chat_msgs.resize(msg_start);
        g_last_stop_reason = 3;
        LOGw("%s: User prompt exceeds available context (%d > %d)",
             __func__, (int) user_tokens.size(), max_available);
        return -10;
    }

    const int needed_for_turn = (int) user_tokens.size() + 32;
    if (!evict_oldest_turns_for_space(needed_for_turn)) {
        if (chat_msgs.size() > msg_start) chat_msgs.resize(msg_start);
        g_last_stop_reason = 3;
        LOGw("%s: Context full and cannot shift for user turn (tokens=%d, pos=%d, n_ctx=%d)",
             __func__, (int) user_tokens.size(), (int) current_position, g_n_ctx);
        return -10;
    }

    const llama_pos turn_start = current_position;
    const auto t0 = std::chrono::steady_clock::now();
    const int dec_rc = decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true);
    if (dec_rc != 0) {
        if (chat_msgs.size() > msg_start) chat_msgs.resize(msg_start);
        return dec_rc;
    }
    g_last_prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count();

    g_active_turn_start_pos = turn_start;
    g_active_turn_msg_start = msg_start;
    g_active_turn_open = true;
    stop_generation_position = current_position + n_predict;
    LOGi("%s: User turn prefilled (tokens=%d, pos=%d, prefill_ms=%lld, shifted=%d)",
         __func__, (int) user_tokens.size(), (int) current_position,
         (long long) g_last_prefill_ms, (int) g_last_context_shifted);
    return 0;
}

static bool is_valid_utf8(const char *string) {
    if (!string) { return true; }

    const auto *bytes = (const unsigned char *) string;
    int num;

    while (*bytes != 0x00) {
        if ((*bytes & 0x80) == 0x00) {
            num = 1;
        } else if ((*bytes & 0xE0) == 0xC0) {
            num = 2;
        } else if ((*bytes & 0xF0) == 0xE0) {
            num = 3;
        } else if ((*bytes & 0xF8) == 0xF0) {
            num = 4;
        } else {
            return false;
        }

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) {
                return false;
            }
            bytes += 1;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_generateNextToken(
        JNIEnv *env,
        jobject /*unused*/
) {
    if (current_position >= g_n_ctx - OVERFLOW_HEADROOM) {
        if (!shift_context()) {
            LOGw("%s: Context full and shift unavailable (pos=%d, n_ctx=%d)",
                 __func__, (int) current_position, g_n_ctx);
            g_last_stop_reason = 3;
            return nullptr;
        }
    }

    if (current_position >= stop_generation_position) {
        g_last_stop_reason = 2; // MAX_TOKENS (can continue)
        LOGi("%s: Reached token cap at pos=%d", __func__, (int) stop_generation_position);
        return nullptr;
    }

    const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token_id, true);

    g_batch.clear();
    g_batch.add(new_token_id, current_position, 0, true);
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
        LOGe("%s: llama_decode() failed for generated token", __func__);
        g_last_stop_reason = 4;
        return nullptr;
    }

    current_position++;
    g_last_generated_tokens++;

    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token_id)) {
        g_last_stop_reason = 1; // EOG
        if (common_chat_templates_was_explicit(g_chat_templates.get())) {
            common_chat_msg asst_msg;
            asst_msg.role = ROLE_ASSISTANT;
            asst_msg.content = assistant_ss.str();
            chat_msgs.push_back(asst_msg);
        }
        if (g_active_turn_open) {
            g_chat_turns.push_back(ChatTurnSpan{
                g_active_turn_start_pos,
                current_position,
                g_active_turn_msg_start,
                chat_msgs.size()
            });
            g_active_turn_open = false;
        }
        LOGi("%s: Turn finished EOG (gen_tokens=%d, pos=%d)",
             __func__, g_last_generated_tokens, (int) current_position);
        return nullptr;
    }

    auto new_token_chars = common_token_to_piece(g_context, new_token_id);
    cached_token_chars += new_token_chars;

    jstring result = nullptr;
    if (is_valid_utf8(cached_token_chars.c_str())) {
        result = env->NewStringUTF(cached_token_chars.c_str());
        // Privacy: never log generated text content.
        assistant_ss << cached_token_chars;
        cached_token_chars.clear();
    } else {
        result = env->NewStringUTF("");
    }
    return result;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_extendGenerationNative(
        JNIEnv * /*env*/,
        jobject /*unused*/,
        jint extra_tokens
) {
    if (g_context == nullptr || g_model == nullptr || extra_tokens <= 0) { return 1; }
    if (current_position >= g_n_ctx - OVERFLOW_HEADROOM && !shift_context()) {
        g_last_stop_reason = 3;
        return -10;
    }
    g_last_stop_reason = 0;
    g_last_generated_tokens = 0;
    stop_generation_position = current_position + extra_tokens;
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_getLastChatMetaNative(
        JNIEnv *env,
        jobject /*unused*/
) {
    std::ostringstream oss;
    oss << g_last_prefill_ms << "|"
        << g_last_stop_reason << "|"
        << (g_last_context_shifted ? 1 : 0) << "|"
        << g_last_generated_tokens << "|"
        << current_position << "|"
        << g_n_ctx;
    return env->NewStringUTF(oss.str().c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_resetToSystemPromptNative(JNIEnv * /*env*/, jobject /*unused*/) {
    if (g_context == nullptr || g_model == nullptr) { return 1; }
    reset_short_term_states();
    g_chat_turns.clear();
    g_active_turn_open = false;
    if (chat_msgs.size() > 1) {
        chat_msgs.resize(1);
    }
    llama_memory_seq_rm(llama_get_memory(g_context), 0, system_prompt_position, -1);
    current_position = system_prompt_position;

    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_sampler = new_sampler(g_temp, g_grammar_str, g_top_p, g_top_k, g_repeat_penalty);
    return g_sampler ? 0 : 2;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_clearKvCacheNative(
        JNIEnv * /*env*/,
        jobject /*unused*/,
        jboolean clear_data
) {
    reset_long_term_states(false);
    reset_short_term_states();
    if (g_context != nullptr) {
        llama_memory_clear(llama_get_memory(g_context), static_cast<bool>(clear_data));
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_freeContextOnlyNative(JNIEnv * /*env*/, jobject /*unused*/) {
    reset_long_term_states(false);
    reset_short_term_states();
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_batch = common_batch();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
}

extern "C"
JNIEXPORT jlong JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_saveSystemPromptStateNative(JNIEnv * /*env*/, jobject /*unused*/) {
    if (g_context == nullptr || g_model == nullptr || system_prompt_position <= 0) { return -1; }
    const size_t sz = llama_state_seq_get_size(g_context, 0);
    if (sz == 0) { return -2; }
    g_saved_sys_state.resize(sz);
    const size_t written = llama_state_seq_get_data(g_context, g_saved_sys_state.data(), sz, 0);
    if (written == 0) {
        g_saved_sys_state.clear();
        return -3;
    }
    g_saved_sys_state.resize(written);
    g_saved_sys_pos = system_prompt_position;
    g_saved_chat_msgs.clear();
    if (!chat_msgs.empty()) {
        g_saved_chat_msgs.push_back(chat_msgs.front());
    }
    return static_cast<jlong>(written);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_restoreSystemPromptStateNative(JNIEnv * /*env*/, jobject /*unused*/) {
    if (g_context == nullptr || g_model == nullptr || g_saved_sys_state.empty()) { return 1; }
    reset_short_term_states();
    llama_memory_clear(llama_get_memory(g_context), false);
    const size_t read = llama_state_seq_set_data(g_context, g_saved_sys_state.data(), g_saved_sys_state.size(), 0);
    if (read == 0) { return 2; }
    chat_msgs = g_saved_chat_msgs;
    system_prompt_position = g_saved_sys_pos;
    current_position = g_saved_sys_pos;
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_sampler = new_sampler(g_temp, g_grammar_str, g_top_p, g_top_k, g_repeat_penalty);
    return g_sampler ? 0 : 3;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_unload(JNIEnv * /*unused*/, jobject /*unused*/) {
    reset_long_term_states();
    reset_short_term_states();
    g_saved_sys_state.clear();
    g_saved_sys_state.shrink_to_fit();
    g_saved_chat_msgs.clear();
    g_saved_sys_pos = 0;

    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

static std::vector<std::string> split_csv(const std::string &csv) {
    std::vector<std::string> items;
    std::stringstream ss(csv);
    std::string item;
    while (std::getline(ss, item, ',')) {
        if (!item.empty()) items.push_back(item);
    }
    return items;
}

struct OptionTrieNode {
    std::map<llama_token, OptionTrieNode> children;
    std::vector<int> leaf_option_indices;
};

static double log_softmax_subset(
        const float *logits,
        const std::vector<llama_token> &tokens,
        std::vector<double> &out_log_probs
) {
    out_log_probs.resize(tokens.size());
    double max_logit = -1e30;
    for (llama_token tok : tokens) {
        const double l = static_cast<double>(logits[tok]);
        if (l > max_logit) max_logit = l;
    }
    double sum_exp = 0.0;
    for (size_t i = 0; i < tokens.size(); i++) {
        sum_exp += std::exp(static_cast<double>(logits[tokens[i]]) - max_logit);
    }
    const double log_z = max_logit + std::log(std::max(sum_exp, 1e-30));
    for (size_t i = 0; i < tokens.size(); i++) {
        out_log_probs[i] = static_cast<double>(logits[tokens[i]]) - log_z;
    }
    return log_z;
}

static bool score_option_trie(
        const OptionTrieNode &node,
        llama_pos pos,
        double prefix_log_prob,
        const float *current_logits,
        std::vector<double> &option_log_probs,
        int &eval_nodes
) {
    for (int idx : node.leaf_option_indices) {
        option_log_probs[idx] = prefix_log_prob;
    }
    if (node.children.empty()) {
        return true;
    }

    if (node.children.size() == 1) {
        const auto &only = *node.children.begin();
        const OptionTrieNode &child = only.second;
        if (child.children.empty()) {
            return score_option_trie(child, pos, prefix_log_prob, nullptr, option_log_probs, eval_nodes);
        }
        // Only decode when a deeper descendant actually branches.
        g_batch.clear();
        g_batch.add(only.first, pos, 0, child.children.size() > 1);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            return false;
        }
        eval_nodes++;
        const float *next_logits = child.children.size() > 1 ? llama_get_logits_ith(g_context, -1) : nullptr;
        const bool ok = score_option_trie(child, pos + 1, prefix_log_prob, next_logits, option_log_probs, eval_nodes);
        llama_memory_seq_rm(llama_get_memory(g_context), 0, pos, -1);
        return ok;
    }

    // Branching node: normalize softmax strictly over the valid grammar next-token set.
    if (current_logits == nullptr) {
        return false;
    }
    std::vector<llama_token> branch_tokens;
    branch_tokens.reserve(node.children.size());
    for (const auto &kv : node.children) {
        branch_tokens.push_back(kv.first);
    }
    std::vector<double> branch_log_probs;
    log_softmax_subset(current_logits, branch_tokens, branch_log_probs);

    size_t b_idx = 0;
    for (const auto &kv : node.children) {
        const llama_token tok = kv.first;
        const OptionTrieNode &child = kv.second;
        const double child_lp = prefix_log_prob + branch_log_probs[b_idx++];

        if (child.children.empty()) {
            if (!score_option_trie(child, pos + 1, child_lp, nullptr, option_log_probs, eval_nodes)) {
                return false;
            }
            continue;
        }

        if (pos >= g_n_ctx - OVERFLOW_HEADROOM) {
            return false;
        }
        g_batch.clear();
        g_batch.add(tok, pos, 0, child.children.size() > 1);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            return false;
        }
        eval_nodes++;
        const float *next_logits = child.children.size() > 1 ? llama_get_logits_ith(g_context, -1) : nullptr;
        const bool ok = score_option_trie(child, pos + 1, child_lp, next_logits, option_log_probs, eval_nodes);
        llama_memory_seq_rm(llama_get_memory(g_context), 0, pos, -1);
        if (!ok) {
            return false;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_classifyWithGrammarNative(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jstring joptions_csv
) {
    if (g_context == nullptr || g_model == nullptr) {
        return env->NewStringUTF("ERR|not_ready");
    }

    const char *raw_opts = env->GetStringUTFChars(joptions_csv, nullptr);
    const std::string options_csv(raw_opts ? raw_opts : "");
    if (raw_opts) env->ReleaseStringUTFChars(joptions_csv, raw_opts);

    const std::vector<std::string> options = split_csv(options_csv);
    if (options.size() < 2) {
        return env->NewStringUTF("ERR|need_at_least_2_options");
    }

    reset_short_term_states();
    const char *user_prompt = env->GetStringUTFChars(juser_prompt, nullptr);
    std::string formatted_user_prompt(user_prompt ? user_prompt : "");
    if (user_prompt) env->ReleaseStringUTFChars(juser_prompt, user_prompt);

    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, formatted_user_prompt);
    }

    const auto t_prompt_0 = std::chrono::steady_clock::now();
    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    const int max_batch_size = g_n_ctx - OVERFLOW_HEADROOM;
    if ((int) user_tokens.size() > max_batch_size) {
        user_tokens.resize(max_batch_size);
    }
    if (decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true)) {
        return env->NewStringUTF("ERR|prompt_decode_failed");
    }
    const double prompt_ms = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - t_prompt_0
    ).count();

    const auto t_score_0 = std::chrono::steady_clock::now();
    OptionTrieNode root;
    for (size_t i = 0; i < options.size(); i++) {
        auto toks = common_tokenize(g_context, options[i], false, false);
        if (toks.empty()) {
            return env->NewStringUTF("ERR|empty_option_tokens");
        }
        OptionTrieNode *cur = &root;
        for (llama_token t : toks) {
            cur = &cur->children[t];
        }
        cur->leaf_option_indices.push_back(static_cast<int>(i));
    }

    std::vector<double> option_log_probs(options.size(), -1e30);
    int eval_nodes = 0;
    const float *base_logits = llama_get_logits_ith(g_context, -1);
    if (!score_option_trie(root, current_position, 0.0, base_logits, option_log_probs, eval_nodes)) {
        return env->NewStringUTF("ERR|trie_scoring_failed");
    }

    std::vector<std::pair<double, int>> ranked;
    ranked.reserve(options.size());
    double sum_p = 0.0;
    for (size_t i = 0; i < options.size(); i++) {
        const double p = std::exp(option_log_probs[i]);
        sum_p += p;
        ranked.emplace_back(p, static_cast<int>(i));
    }
    std::sort(ranked.begin(), ranked.end(), [](const auto &a, const auto &b) {
        return a.first > b.first;
    });

    const double score_ms = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - t_score_0
    ).count();

    const auto fmt_p = [](double v) {
        std::ostringstream s;
        s << std::fixed << std::setprecision(4) << v;
        return s.str();
    };

    std::ostringstream out;
    out << "OK"
        << "|chosen=" << options[ranked[0].second]
        << "|prob=" << fmt_p(ranked[0].first);
    if (ranked.size() > 1) {
        out << "|alt1=" << options[ranked[1].second] << ":" << fmt_p(ranked[1].first);
    }
    if (ranked.size() > 2) {
        out << "|alt2=" << options[ranked[2].second] << ":" << fmt_p(ranked[2].first);
    }
    out << "|promptMs=" << fmt_p(prompt_ms)
        << "|scoreMs=" << fmt_p(score_ms)
        << "|evalNodes=" << eval_nodes
        << "|sumProb=" << fmt_p(sum_p);
    return env->NewStringUTF(out.str().c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_shutdown(JNIEnv *, jobject /*unused*/) {
    llama_backend_free();
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_verifyPosixMmapNative(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jfile_path
) {
    if (jfile_path == nullptr) {
        return env->NewStringUTF("ERR|invalid_arg|errno=22 (null path)");
    }

    const char *file_path = env->GetStringUTFChars(jfile_path, nullptr);
    if (file_path == nullptr) {
        return env->NewStringUTF("ERR|jni_str|errno=12 (GetStringUTFChars failed)");
    }

    std::string path_copy(file_path);
    env->ReleaseStringUTFChars(jfile_path, file_path);

    const auto start = std::chrono::steady_clock::now();
    const int fd = open(path_copy.c_str(), O_RDONLY);
    if (fd < 0) {
        const int err = errno;
        std::ostringstream oss;
        oss << "ERR|open|errno=" << err << " (" << std::strerror(err) << ")";
        return env->NewStringUTF(oss.str().c_str());
    }

    struct stat st {};
    if (fstat(fd, &st) != 0) {
        const int err = errno;
        close(fd);
        std::ostringstream oss;
        oss << "ERR|fstat|errno=" << err << " (" << std::strerror(err) << ")";
        return env->NewStringUTF(oss.str().c_str());
    }

    if (!S_ISREG(st.st_mode) || st.st_size <= 0) {
        close(fd);
        std::ostringstream oss;
        oss << "ERR|stat_size|errno=22 (not a non-empty regular file, size=" << st.st_size << ")";
        return env->NewStringUTF(oss.str().c_str());
    }

    const size_t file_size = static_cast<size_t>(st.st_size);
    void *mapped = mmap(nullptr, file_size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (mapped == MAP_FAILED) {
        const int err = errno;
        close(fd);
        std::ostringstream oss;
        oss << "ERR|mmap|errno=" << err << " (" << std::strerror(err) << ")";
        return env->NewStringUTF(oss.str().c_str());
    }

    const auto *bytes = static_cast<const unsigned char *>(mapped);
    const size_t magic_len = std::min<size_t>(8, file_size);
    std::ostringstream magic_oss;
    for (size_t i = 0; i < magic_len; i++) {
        const unsigned char ch = bytes[i];
        if (std::isprint(ch)) {
            magic_oss << static_cast<char>(ch);
        } else {
            magic_oss << "\\x" << std::hex << std::setw(2) << std::setfill('0') << static_cast<int>(ch);
        }
    }

    // Touch first, middle, and last byte directly through the mmap address without copying the file.
    volatile unsigned char probe_acc = bytes[0];
    probe_acc = static_cast<unsigned char>(probe_acc ^ bytes[file_size / 2]);
    probe_acc = static_cast<unsigned char>(probe_acc ^ bytes[file_size - 1]);
    (void) probe_acc;

    munmap(mapped, file_size);
    close(fd);

    const auto elapsed_us = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - start
    ).count();

    std::ostringstream res;
    res << "OK|sizeBytes=" << file_size
        << "|mapUs=" << elapsed_us
        << "|magic=" << magic_oss.str()
        << "|path=" << path_copy;
    LOGi("verifyPosixMmap: %s", res.str().c_str());
    return env->NewStringUTF(res.str().c_str());
}
