# Understanding Your NDK + llama.cpp Implementation — A Complete Guide

> [!NOTE]
> This guide walks you through every piece of the native C++/JNI/llama.cpp integration in [DailyTool](file:///home/prem/Prem/Android/DailyTool), explains what each part does, assesses it against the [architecture plan](file:///home/prem/Prem/Android/DailyTool/PRODUCT_ARCHITECTURE_AND_DEVELOPMENT_PLAN.md), and gives you reading resources to build deep understanding.

---

## 1. The Big Picture — How the Layers Connect

Your app has **four layers** that bridge Kotlin UI code all the way down to raw CPU math:

```mermaid
flowchart TD
    A["Your Kotlin Code<br/><b>LlamaCppEngine.kt</b>"] -->|"calls"| B["Arm AI Chat Library<br/><b>InferenceEngineImpl.kt</b>"]
    B -->|"JNI calls via<br/>System.loadLibrary('ai-chat')"| C["C++ JNI Bridge<br/><b>ai_chat.cpp</b>"]
    C -->|"calls llama.cpp API"| D["llama.cpp Library<br/>(GGUF loader, tokenizer,<br/>sampler, KV-cache, ARM NEON math)"]
    
    style A fill:#4CAF50,color:white
    style B fill:#2196F3,color:white
    style C fill:#FF9800,color:white
    style D fill:#9C27B0,color:white
```

**In plain English:**
1. Your Kotlin code says "load this model" or "generate text from this prompt"
2. That call goes to a Kotlin wrapper (`InferenceEngineImpl`) that manages thread safety and state
3. That wrapper calls C++ functions via **JNI** (Java Native Interface) — the bridge between JVM and native code
4. The C++ code uses the **llama.cpp library** to do the actual heavy math (matrix multiplications, attention, sampling) on the CPU using **ARM NEON** vector instructions

---

## 2. File-by-File Walkthrough

### 2.1 Layer 1: Your Code — `LlmEngine` Interface + `LlamaCppEngine`

📄 [LlmEngine.kt](file:///home/prem/Prem/Android/DailyTool/app/src/main/java/io/github/premkumar4701/dailytool/engine/llm/LlmEngine.kt)

This is a **clean abstraction interface** — your app's contract for "what can a language model do?":

```kotlin
interface LlmEngine {
    val isInitialized: Boolean
    suspend fun loadModel(modelPath: String): Result<Unit>     // Load a .gguf file
    suspend fun setSystemPrompt(systemPrompt: String): Result<Unit>  // Set behavior instructions
    fun generate(userPrompt: String, maxTokens: Int = 512): Flow<String>  // Stream tokens
    suspend fun runBenchmark(pp: Int = 512, tg: Int = 128): Result<String>  // Speed test
    fun unload()  // Free memory
}
```

**Why this matters:** This interface means your app never directly touches llama.cpp. If you later swap to a different inference engine (LiteRT, MLC-LLM, etc.), you only change the implementation class, not your entire app.

📄 [LlamaCppEngine.kt](file:///home/prem/Prem/Android/DailyTool/app/src/main/java/io/github/premkumar4701/dailytool/engine/llm/LlamaCppEngine.kt)

This is a **thin adapter** that connects your interface to Arm's AI Chat library:

```kotlin
class LlamaCppEngine(private val context: Context) : LlmEngine {
    private val inferenceEngine: InferenceEngine by lazy {
        AiChat.getInstance(context)  // ← Gets the singleton JNI wrapper
    }
    // Each method just delegates to inferenceEngine
}
```

> [!TIP]
> The `by lazy` pattern means the native library isn't loaded until you first access `inferenceEngine`. This avoids slowing down app startup.

---

### 2.2 Layer 2: The Kotlin JNI Wrapper — `InferenceEngineImpl`

📄 [InferenceEngineImpl.kt](file:///home/prem/Prem/Android/DailyTool/app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt)

This is the **most important Kotlin file** to understand. It does three critical things:

#### A. Declares JNI Methods (Lines 82–110)

```kotlin
@FastNative
private external fun init(nativeLibDir: String)      // Initialize backend
private external fun load(modelPath: String): Int     // Load GGUF model weights
private external fun prepare(): Int                   // Create context, batch, sampler
private external fun processSystemPrompt(systemPrompt: String): Int
private external fun processUserPrompt(userPrompt: String, predictLength: Int): Int
private external fun generateNextToken(): String?     // Sample one token
private external fun unload()                         // Free model memory
private external fun shutdown()                       // Free backend
```

**What is `external`?** It tells the Kotlin compiler: *"This function doesn't have a Kotlin body — its implementation is in C++ code loaded via `System.loadLibrary`."*

**What is `@FastNative`?** An Android optimization hint that skips some JNI overhead for methods that don't need to do complex JNI object manipulation. Makes native calls ~2–3× faster.

#### B. Manages Thread Safety (Lines 123–125)

```kotlin
private val llamaDispatcher = Dispatchers.IO.limitedParallelism(1)  // Single-thread!
private val llamaScope = CoroutineScope(llamaDispatcher + SupervisorJob())
```

**Why single-threaded?** The C++ llama.cpp code uses **global mutable state** (global pointers `g_model`, `g_context`, `g_sampler` in `ai_chat.cpp`). If two Kotlin coroutines called into C++ simultaneously, they'd corrupt each other's data. The single-thread dispatcher acts as a **mutex** — only one operation touches native code at a time.

#### C. Manages State Machine (Lines 51–67 of InferenceEngine.kt)

```
Uninitialized → Initializing → Initialized → LoadingModel → ModelReady
                                                                ↕
                                              ProcessingSystemPrompt / ProcessingUserPrompt / Generating
                                                                ↓
                                                        Error (recoverable)
```

Each JNI call checks the current state and rejects calls that don't make sense (e.g., you can't generate text before loading a model).

#### D. Token Streaming (Lines 217–260)

```kotlin
fun sendUserPrompt(message: String, predictLength: Int): Flow<String> = flow {
    processUserPrompt(message, predictLength)  // Tokenize + prefill
    while (!_cancelGeneration) {
        generateNextToken()?.let { token ->
            if (token.isNotEmpty()) emit(token)   // Stream each token to the UI
        } ?: break  // null = end of generation (EOG token or max reached)
    }
}.flowOn(llamaDispatcher)  // Run on the single-thread dispatcher
```

This is a **cold Flow** — it only starts generating when someone collects it. Each `generateNextToken()` call crosses the JNI boundary to C++, samples one token, and returns it as a String.

---

### 2.3 Layer 3: The C++ JNI Bridge — `ai_chat.cpp`

📄 [ai_chat.cpp](file:///home/prem/Prem/Android/DailyTool/app/src/main/cpp/llama.cpp/examples/llama.android/lib/src/main/cpp/ai_chat.cpp)

This is the **heart of the native integration**. Let me break down each section:

#### A. Global State (Lines 36–41)

```cpp
static llama_model    * g_model;         // The loaded neural network weights
static llama_context  * g_context;       // Runtime state: KV-cache, attention buffers
static common_batch     g_batch;         // Reusable token batch for feeding into the model
static common_chat_templates_ptr g_chat_templates;  // Chat format templates (ChatML, etc.)
static common_sampler * g_sampler;       // Token selection strategy (temperature, top-p, etc.)
```

**What are these?**
- **`llama_model`**: The neural network weights loaded from your `.gguf` file. This is the ~940 MB that gets `mmap`'d into memory. Think of it as the "brain" — it never changes during inference.
- **`llama_context`**: The working memory for inference. Contains the **KV-cache** (key-value cache) which stores computed attention states so the model doesn't recompute them for every new token. This is the ~300 MB that grows as the conversation gets longer.
- **`common_batch`**: A buffer that holds tokens being fed into the model. Think of it as a "work queue" — you fill it with tokens, then tell the model to process them all at once.
- **`common_sampler`**: Decides which token to pick from the model's probability distribution. Temperature 0.3 (line 34) means fairly deterministic — good for tool-calling.

#### B. Initialization — `init()` (Lines 42–57)

```cpp
Java_com_arm_aichat_internal_InferenceEngineImpl_init(JNIEnv *env, jobject, jstring nativeLibDir) {
    llama_log_set(aichat_android_log_callback, nullptr);  // Route C++ logs to Android logcat
    ggml_backend_load_all_from_path(path_to_backend);      // Load CPU compute backends (.so files)
    llama_backend_init();                                   // Initialize GGML compute engine
}
```

**What is `ggml_backend_load_all_from_path`?** GGML (the math library under llama.cpp) has a **plugin architecture**. Different CPU features (NEON, SVE, DotProd) are compiled as separate `.so` shared libraries. This function scans the app's native library directory and loads whichever CPU backends match the device's capabilities. On your ARM phone, it'll find and load the **NEON-optimized** backend.

#### C. Model Loading — `load()` (Lines 59–74)

```cpp
Java_com_arm_aichat_internal_InferenceEngineImpl_load(JNIEnv *env, jobject, jstring jmodel_path) {
    llama_model_params model_params = llama_model_default_params();
    auto *model = llama_model_load_from_file(model_path, model_params);
    g_model = model;
}
```

**What happens inside `llama_model_load_from_file`?**
1. Opens the `.gguf` file
2. Reads the header to understand the model architecture (Qwen 2.5, 1.5B params, Q4_K_M quantization)
3. **`mmap()`s the weight tensors** — this is the key performance trick. Instead of reading 940 MB into RAM, it creates a memory mapping where the OS loads pages on-demand from disk. The first access is slow (page fault), but subsequent accesses are fast (cached in RAM).
4. Sets up the computation graph based on the architecture

#### D. Context + Sampler Setup — `prepare()` (Lines 113–123)

```cpp
Java_com_arm_aichat_internal_InferenceEngineImpl_prepare(JNIEnv *, jobject) {
    auto *context = init_context(g_model);  // Create KV-cache + attention buffers
    g_context = context;
    g_batch = common_batch(context);        // Create token batch buffer
    g_chat_templates = common_chat_templates_init(g_model, "");  // Load chat format from model
    g_sampler = new_sampler(DEFAULT_SAMPLER_TEMP);  // Temperature = 0.3
}
```

Inside `init_context()` (lines 76–105):
```cpp
ctx_params.n_ctx = 8192;      // Maximum context window (tokens the model can "see")
ctx_params.n_batch = 512;      // How many tokens to process at once during prefill
ctx_params.n_threads = ...;    // CPU threads (2–4, leaving 2 cores for the OS)
```

**Why only 2–4 threads?** Mobile CPUs have big.LITTLE architecture (e.g., 4 performance cores + 4 efficiency cores). Using too many threads causes thermal throttling. The code picks `min(4, available_cores - 2)` to stay cool.

#### E. System Prompt Processing — `processSystemPrompt()` (Lines 353–400)

```cpp
// 1. Format using chat template (e.g., ChatML: <|im_start|>system\n...<|im_end|>)
formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, system_prompt);

// 2. Convert text to token IDs
auto system_tokens = common_tokenize(g_context, formatted_system_prompt, ...);

// 3. Feed tokens through the model in batches of 512
decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position);

// 4. Remember where the system prompt ends (for context shifting later)
system_prompt_position = current_position = system_tokens.size();
```

**What is "decoding" / "prefill"?** When you feed tokens into the model, it computes attention for each token and stores the results in the **KV-cache**. This is the "thinking" step — the model processes all the input at once. This is typically faster than generation because all tokens can be processed in parallel (batch processing with NEON SIMD).

#### F. Token Generation — `generateNextToken()` (Lines 486–543)

This is the **autoregressive generation loop** — the most performance-critical code:

```cpp
// 1. Sample the next token from the model's probability distribution
const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
common_sampler_accept(g_sampler, new_token_id, true);

// 2. Feed the new token back into the model (extends the KV-cache by 1 position)
g_batch.clear();
g_batch.add(new_token_id, current_position, 0, true);
llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get());

// 3. Convert token ID to text characters
auto new_token_chars = common_token_to_piece(g_context, new_token_id);

// 4. Handle multi-byte UTF-8 (some characters span multiple tokens)
cached_token_chars += new_token_chars;
if (is_valid_utf8(cached_token_chars.c_str())) {
    result = env->NewStringUTF(cached_token_chars.c_str());  // Return to Kotlin
    cached_token_chars.clear();
}
```

**Why the UTF-8 caching?** Some characters (like emoji 🤖 or CJK characters) are encoded as multiple bytes in UTF-8. A single token might produce only part of a character. The code accumulates bytes until they form a valid UTF-8 string before returning to Kotlin.

#### G. Context Shifting — `shift_context()` (Lines 280–287)

```cpp
static void shift_context() {
    const int n_discard = (current_position - system_prompt_position) / 2;
    // Remove the older half of conversation tokens from KV-cache
    llama_memory_seq_rm(llama_get_memory(g_context), 0, 
                        system_prompt_position, system_prompt_position + n_discard);
    // Shift remaining tokens' positions down
    llama_memory_seq_add(llama_get_memory(g_context), 0, 
                        system_prompt_position + n_discard, current_position, -n_discard);
    current_position -= n_discard;
}
```

**What problem does this solve?** The model has a fixed context window (8192 tokens). When a conversation gets too long, the context fills up. Rather than crashing, this code discards the **older half** of the conversation history (keeping the system prompt intact) and shifts everything down. The model "forgets" older messages but can keep generating.

---

### 2.4 Layer 4: The Build System — `CMakeLists.txt`

📄 [CMakeLists.txt](file:///home/prem/Prem/Android/DailyTool/app/src/main/cpp/CMakeLists.txt)

```cmake
# 1. Include the entire llama.cpp project as a subdirectory
set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/llama.cpp)
add_subdirectory(${LLAMA_SRC} build-llama)

# 2. Build YOUR shared library that links to llama.cpp
add_library(${CMAKE_PROJECT_NAME} SHARED
    llama.cpp/examples/llama.android/lib/src/main/cpp/ai_chat.cpp
)

# 3. Link against llama.cpp's compiled libraries
target_link_libraries(${CMAKE_PROJECT_NAME}
    llama           # Core inference library
    llama-common    # Utility functions (tokenizer, chat templates, sampling)
    android         # Android NDK APIs
    log             # Android logging (__android_log_print)
)
```

And in `build.gradle.kts`:
```kotlin
externalNativeBuild {
    cmake {
        arguments += listOf(
            "-DGGML_BACKEND_DL=ON",        // Load CPU backends as dynamic libraries
            "-DGGML_CPU_ALL_VARIANTS=ON",   // Build ALL CPU optimizations (NEON, SVE, DotProd)
            "-DGGML_NATIVE=OFF",            // Don't use host CPU features (we're cross-compiling!)
        )
    }
}
```

**What is cross-compiling?** Your development machine is x86_64, but the target phone is ARM64. The Android NDK provides a **cross-compiler toolchain** that generates ARM machine code on your x86 machine. `GGML_NATIVE=OFF` is critical — it tells the compiler "don't auto-detect CPU features from the build machine."

---

## 3. How Data Flows: A Complete Request Lifecycle

Here's what happens when you tap "Send Prompt to Model":

```mermaid
sequenceDiagram
    participant UI as Compose UI
    participant VM as LlamaCppEngine
    participant JNI as InferenceEngineImpl
    participant CPP as ai_chat.cpp
    participant LLAMA as llama.cpp Core
    
    UI->>VM: generate("Hello", maxTokens=256)
    VM->>JNI: sendUserPrompt("Hello", 256)
    Note over JNI: Dispatches to single-thread
    JNI->>CPP: processUserPrompt("Hello", 256)
    CPP->>CPP: Format with chat template:<br/>"<|im_start|>user\nHello<|im_end|>"
    CPP->>CPP: Tokenize → [token_ids...]
    CPP->>LLAMA: llama_process(batch_of_tokens)
    Note over LLAMA: Matrix multiplications<br/>using ARM NEON SIMD<br/>Fills KV-cache
    LLAMA-->>CPP: Logits computed
    
    loop Until EOG or max tokens
        JNI->>CPP: generateNextToken()
        CPP->>LLAMA: common_sampler_sample()
        Note over LLAMA: Apply temperature 0.3<br/>Pick most likely token
        LLAMA-->>CPP: token_id = 1234
        CPP->>LLAMA: llama_process(single_token)
        Note over LLAMA: Extend KV-cache by 1
        CPP->>CPP: Convert token_id → "Hello"
        CPP-->>JNI: "Hello" (UTF-8 string)
        JNI-->>VM: emit("Hello") via Flow
        VM-->>UI: Display "Hello" in chat
    end
```

---

## 4. Assessment Against the Architecture Plan

### ✅ What's Correctly Implemented

| Plan Requirement | Implementation | Status |
|:-----------------|:---------------|:------:|
| Compile llama.cpp JNI with ARM NEON | CMakeLists.txt + NDK 30 + `GGML_CPU_ALL_VARIANTS=ON` | ✅ |
| `LlmEngine` interface decoupled from llama.cpp | Interface + LlamaCppEngine adapter pattern | ✅ |
| SAF `.gguf` file import | `ActivityResultContracts.OpenDocument` in MainActivity | ✅ |
| Token streaming via Flow | `sendUserPrompt()` returns `Flow<String>` | ✅ |
| Single-threaded native access | `Dispatchers.IO.limitedParallelism(1)` | ✅ |
| Benchmark harness | `benchModel()` with pp/tg measurement | ✅ |
| ARM NEON + KleidiAI flags | CMakeLists.txt line 18–19 | ✅ |
| Chat template support | `common_chat_templates_init` from model metadata | ✅ |
| Context overflow handling | `shift_context()` discards older half | ✅ |
| Dynamic backend loading | `GGML_BACKEND_DL=ON` + `ggml_backend_load_all_from_path` | ✅ |

### 🟡 Gaps Between Plan and Implementation

| Plan Requirement (§17 Task) | What's Missing | Priority |
|:----------------------------|:---------------|:--------:|
| **Task 1.2: `nativeEvictKvCache`** | The plan specifies a `nativeEvictKvCache` JNI function for memory management during heavy image processing. The current C++ code has `reset_long_term_states(clear_kv_cache=true)` but no **standalone KV-cache eviction** that preserves the model and system prompt. | Medium (needed for Phase 2 image pipeline) |
| **Task 1.4: GBNF grammar generator** | No GBNF/grammar support exists yet. The plan requires `nativeGenerateWithGrammar` — the current `generateNextToken()` does unconstrained sampling. This is the mechanism that forces the SLM to output valid JSON. | High (Phase 1 blocker) |
| **Task 1.5: `SkillValidator`** | Not yet implemented — depends on GBNF being wired first. | High (Phase 1 blocker) |
| **Task 1.3: Thread-safe Mutex** | The plan says Kotlin coroutine `Mutex`. The implementation uses `limitedParallelism(1)` which achieves the same goal differently. This is **functionally equivalent** and arguably better — not a real gap. | ✅ Fine as-is |
| **SHA-256 integrity verification** | The SAF import in `MainActivity.kt` copies the file but does no checksum validation. | Low (can add in Phase 1) |
| **System prompt not wired to plan's §9.3 prompt** | `setSystemPrompt()` exists but nothing calls it yet — the benchmark screen doesn't set a system prompt before generating. | Medium (needed for Phase 1) |

### 🔵 Code Quality Notes

1. **The `com.arm.aichat` package** — This code comes from [Arm's llama.android example](https://github.com/ggml-org/llama.cpp/tree/master/examples/llama.android). The agent correctly copied the Kotlin files from the llama.cpp repo's examples into your source tree and your CMake references the C++ from the same location. This is a valid approach for a spike, but for production you'll want to either:
   - Git-submodule just llama.cpp and write your own JNI wrapper (more control)
   - Or keep this but acknowledge it as a third-party dependency

2. **Global C++ state** — All the `static` globals in `ai_chat.cpp` mean you can only have **one model loaded at a time** across the entire app. This is fine for your architecture (single-session design), but be aware of it.

3. **`runBlocking` in `cleanUp()` and `destroy()`** — This blocks the calling thread. If called from the main thread, it could cause an ANR. The current code paths look safe (called from `onDestroy`), but be cautious.

---

## 5. Key Concepts to Study

### 5.1 JNI (Java Native Interface)

**What it is:** The bridge between JVM (Kotlin/Java) and native (C/C++) code.

**How it works in your project:**
1. Kotlin declares `external fun load(modelPath: String): Int`
2. C++ implements `Java_com_arm_aichat_internal_InferenceEngineImpl_load(JNIEnv *env, jobject, jstring jmodel_path)`
3. The function name follows a strict convention: `Java_<package>_<class>_<method>`
4. `System.loadLibrary("ai-chat")` loads your compiled `.so` file and links the functions

**Reading:**
- [Android NDK JNI Tips](https://developer.android.com/training/articles/perf-jni) — Official guide, covers `JNIEnv`, string handling, threading rules
- [JNI Functions Reference](https://docs.oracle.com/javase/8/docs/technotes/guides/jni/spec/functions.html) — What `GetStringUTFChars`, `NewStringUTF`, etc. do

### 5.2 CMake + NDK

**What it is:** CMake is a build system generator. The Android NDK provides a CMake toolchain file that configures cross-compilation for ARM.

**How it works in your project:**
1. `build.gradle.kts` says "use this CMakeLists.txt with these arguments"
2. Gradle invokes CMake with the NDK's toolchain file
3. CMake generates build commands for `arm64-v8a` (and `x86_64` for emulator)
4. The NDK's Clang compiler compiles your C++ into `.so` shared libraries
5. These `.so` files are packaged inside the APK under `lib/arm64-v8a/`

**Reading:**
- [Android NDK CMake Guide](https://developer.android.com/ndk/guides/cmake) — How CMake works with Android
- [Add C/C++ to Android Project](https://developer.android.com/studio/projects/add-native-code) — End-to-end walkthrough

### 5.3 llama.cpp Architecture

**What it is:** A C/C++ library for running LLM inference on consumer hardware. It supports quantized GGUF model files and uses hardware-specific SIMD instructions for fast math.

**Key concepts:**
- **GGUF format** — A binary file format for storing quantized model weights + metadata (architecture, tokenizer, chat template)
- **Quantization (Q4_K_M)** — Reduces 16-bit weights to 4-bit, shrinking model size by ~4× with minimal quality loss
- **KV-cache** — Stores computed attention key/value pairs so they don't need recomputation on each new token
- **mmap** — Memory-mapping the model file so the OS handles loading/unloading pages on demand
- **GBNF** — A grammar format (similar to BNF) that constrains model output to match a specific syntax (e.g., valid JSON)

**Reading:**
- [llama.cpp README](https://github.com/ggml-org/llama.cpp) — Start here
- [GGUF format spec](https://github.com/ggml-org/ggml/blob/master/docs/gguf.md) — Understand the file format
- [llama.cpp GBNF guide](https://github.com/ggml-org/llama.cpp/blob/master/grammars/README.md) — Grammar-constrained generation (you'll need this for Phase 1)
- [llama.cpp Android example](https://github.com/ggml-org/llama.cpp/tree/master/examples/llama.android) — The source of your Arm AI Chat code

### 5.4 ARM NEON SIMD

**What it is:** NEON is ARM's SIMD (Single Instruction, Multiple Data) instruction set. It processes 128-bit vectors (e.g., 4 floats or 16 bytes) in a single CPU cycle.

**Why it matters for your app:** Each token generation involves millions of multiply-add operations. NEON processes 4 of them simultaneously, giving ~4× speedup over scalar code. The `GGML_CPU_ALL_VARIANTS=ON` flag tells llama.cpp to compile optimized kernels for different ARM SIMD levels (NEON, DotProd, SVE) and pick the best one at runtime.

**Reading:**
- [ARM NEON Overview](https://developer.arm.com/Architectures/Neon) — What NEON is and why
- [GGML backend architecture](https://github.com/ggml-org/ggml/blob/master/docs/backend.md) — How GGML selects and uses hardware backends

### 5.5 Memory Mapping (mmap)

**What it is:** A system call that maps a file into the process's virtual address space. Instead of `read()`ing a file into a buffer, you tell the OS "make this file look like memory" and access it with normal pointer operations.

**Why your app uses it:** Loading 940 MB of model weights with `read()` would:
1. Allocate 940 MB of heap memory
2. Copy 940 MB from disk to RAM
3. Take several seconds

With `mmap()`:
1. No allocation — the OS maps the file into virtual memory
2. No copy — pages are loaded on-demand when first accessed
3. Near-instant "load" — only the pages you touch get loaded into physical RAM
4. The OS can evict pages under memory pressure and reload them later

**Reading:**
- [mmap man page](https://man7.org/linux/man-pages/man2/mmap.2.html) — The system call
- [Understanding mmap for ML models](https://huggingface.co/docs/safetensors/en/speed#memory-mapping) — HuggingFace explains why mmap is used for model loading

---

## 6. How to Verify the Spike on a Device

The implementation is marked "Ready for Device Run & Benchmark." Here's the test procedure:

1. **Get a model file:** Download `qwen2.5-1.5b-instruct-q4_k_m.gguf` (~940 MB) from [HuggingFace](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF)
2. **Copy to phone:** Push it to `/sdcard/Download/` or any accessible location
3. **Build and install the app** on a physical ARM64 device (not emulator — NEON performance differs)
4. **Tap "Pick .gguf Model"** → select the file → wait for copy + load
5. **Tap "Run Benchmark"** → note the pp (prompt processing) and tg (text generation) speeds
6. **Send a test prompt** → verify token streaming works

**Expected results on Snapdragon 778G / 6 GB:**
- Load time: <2 seconds
- Prompt processing: ~200–400 tok/s (batch NEON)
- Text generation: ~15–25 tok/s (sequential)
- Peak RAM: ~1.3–1.5 GB

---

## 7. What to Build Next (Plan Alignment)

Based on the plan's Phase 0 → Phase 1 progression:

```mermaid
flowchart LR
    A["✅ Spike 1<br/>llama.cpp NDK"] --> B["Spike 2<br/>Play Asset Delivery"]
    A --> C["Spike 3<br/>Passport Photo"]
    A --> D["Spike 4<br/>SQLite FTS5"]
    B --> E["Phase 1<br/>GBNF Grammar<br/>+ SkillValidator"]
    E --> F["Phase 1<br/>System Prompt<br/>(§9.3)"]
```

The most impactful next step for the LLM engine is **GBNF grammar-constrained generation** (Task 1.4) — this is what makes the model reliably output JSON tool calls instead of free-form text. Without it, the entire Skill system can't work.
