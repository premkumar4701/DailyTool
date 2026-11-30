# Build/Install Fix Review — Uncommitted Changes

> **Reviewed:** 2026-11-30
> **Status:** 🟡 **5 required fixes, 2 informational notes**
> **Scope:** 7 files, 64 insertions, 20 deletions (uncommitted working-tree diff on commit `2758706`)
> **Purpose:** Agent changes to make `assembleDebug` → install succeed
> **Previous Review:** Spike 1 completion review (superseded by this document)

---

## 1. Required Fixes

### 1.1 🔴 Add `_nativeLibLoaded` guard before calling JNI `unload()` in error recovery

**File:** [InferenceEngineImpl.kt](./app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt) — `loadModel()` function, lines 154–158

**Problem:** The new `Error` → `unload()` recovery path will crash if the error was a native library load failure (`UnsatisfiedLinkError` from `System.loadLibrary("ai-chat")`). In that case, the JNI `unload()` function is not bound, so calling it throws another `UnsatisfiedLinkError`.

**Current code:**
```kotlin
is InferenceEngine.State.Error -> {
    Log.w(TAG, "Recovering from Error state before loading model...")
    unload()  // ← CRASHES if native lib never loaded
    _state.value = InferenceEngine.State.Initialized
}
```

**Fix:** Add a `_nativeLibLoaded` boolean that is set to `true` after `System.loadLibrary("ai-chat")` succeeds in `init{}`. Guard the `unload()` call:

```kotlin
// Add field:
@Volatile
private var _nativeLibLoaded = false

// In init{} block, after System.loadLibrary succeeds:
_nativeLibLoaded = true

// In loadModel() Error recovery:
is InferenceEngine.State.Error -> {
    Log.w(TAG, "Recovering from Error state before loading model...")
    if (_nativeLibLoaded) unload()
    _state.value = InferenceEngine.State.Initialized
}
```

Also guard the `cleanUp()` and `destroy()` methods similarly.

---

### 1.2 🔴 `useLegacyPackaging` must be debug-only — release builds must not double-store native libraries

**Files:**
- [build.gradle.kts](./app/build.gradle.kts) L70–72
- [CMakeLists.txt](./app/src/main/cpp/CMakeLists.txt) L38–39

**Problem:** `useLegacyPackaging = true` extracts `.so` files from the APK onto disk at install time. This means every native library exists twice (inside APK + on disk), increasing installed size. This is unacceptable for release builds. The architecture plan (§2.2 NFR-04) targets a base APK ≤ 35 MB and explicitly calls for "zero double-copy storage waste."

**Root cause:** `useLegacyPackaging` is needed because GGML backends are configured as dynamically loaded plugins (`GGML_BACKEND_DL=ON` + `GGML_CPU_ALL_VARIANTS=ON`). The `ggml_backend_load_all_from_path(nativeLibDir)` call in `ai_chat.cpp` uses `dlopen()` to scan and load `.so` files from a directory, which requires real filesystem files — not APK-embedded ones.

**Fix — two-tier approach:**

1. **Debug builds:** Keep `useLegacyPackaging = true` and `GGML_BACKEND_DL=ON` with `GGML_CPU_ALL_VARIANTS=ON` for emulator/device testing with full CPU variant probing.

2. **Release builds:** Set `GGML_BACKEND_DL=OFF` and `GGML_CPU_ALL_VARIANTS=OFF`. This statically links the CPU backend into `libai-chat.so`, eliminating the need for `dlopen()` and `useLegacyPackaging`. Use `GGML_CPU_ARM_ARCH` to target the baseline ARM feature set (ARMv8.2 with DOTPROD is a good baseline for minSdk 28 devices).

**In `build.gradle.kts`:**
```kotlin
packaging {
    jniLibs {
        // Only needed for debug where GGML_BACKEND_DL dynamically loads backend .so files
        val isReleaseBuild = gradle.startParameter.taskNames.any {
            it.contains("Release", ignoreCase = true)
        }
        useLegacyPackaging = !isReleaseBuild
    }
}
```

**In `CMakeLists.txt`, make the backend strategy build-type aware:**
```cmake
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    # Static backend: single .so, no dlopen, no useLegacyPackaging needed
    set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
else()
    # Dynamic backends: multiple .so files, needs useLegacyPackaging
    set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
endif()
```

**In `ai_chat.cpp` `init()`, conditionally load backends:**
```cpp
#ifdef GGML_BACKEND_DL
    ggml_backend_load_all_from_path(path_to_backend);
#endif
    llama_backend_init();
```

> **Note:** When `GGML_BACKEND_DL=OFF`, `llama_backend_init()` automatically registers the statically linked CPU backend. The `ggml_backend_reg_count() == 0` safety check in `load()` still works correctly in both modes.

> **Impact:** This is a moderate change spanning CMake, Gradle, and one C++ file. If this is too large for the current commit, it is acceptable to keep `useLegacyPackaging = true` globally for now and file this as a **Phase 1 task** — but it **must** be resolved before any release build.

---

### 1.3 🟡 Fix `pl=0` → `pl=1` in benchmark call

**File:** [LlamaCppEngine.kt](./app/src/main/java/io/github/premkumar4701/dailytool/engine/llm/LlamaCppEngine.kt) L33

**Problem (carried from prior review §4.2):** The benchmark is called with `pl = 0`. In `ai_chat.cpp` the text generation benchmark loop is `for (j = 0; j < pl; j++)` — with `pl=0` the inner loop never executes, so each tg iteration processes an empty batch. The reported tg speed is meaningless.

**Fix:**
```kotlin
inferenceEngine.bench(pp = pp, tg = tg, pl = 1, nr = 1)
```

**Impact:** One-character fix. Benchmark tg numbers are currently wrong without this.

---

### 1.4 🟡 Fix `stop_generation_position` double-counting user prompt tokens

**File:** [ai_chat.cpp](./app/src/main/cpp/ai_chat.cpp) L410

**Problem (carried from prior review §4.3):** After processing the user prompt, `current_position` is already incremented by `user_prompt_size` (line 409). The stop calculation then adds `user_prompt_size` again:

```cpp
// Line 409: current_position += user_prompt_size;  (already done)
// Line 410:
stop_generation_position = current_position + user_prompt_size + n_predict;
//                                            ^^^^^^^^^^^^^^^^ double-counted
```

This generates `user_prompt_size + n_predict` tokens instead of `n_predict`.

**Fix:**
```cpp
stop_generation_position = current_position + n_predict;
```

**Impact:** One-line fix. Currently over-generates by ~20 tokens per call (harmless but mathematically wrong and wastes inference time).

---

### 1.5 🟡 Record memory footprint from physical device

**Problem (carried from prior review §4.1):** The spike's acceptance criteria include measuring "resident memory footprint" but no programmatic capture exists. The new `loadElapsedMs` timing in `MainActivity.kt` partially addresses cold-start, but actual memory numbers are still needed.

**Action:** Run on a physical device and record the output of:
```bash
adb shell dumpsys meminfo io.github.premkumar4701.dailytool
```
Capture **Native Heap**, **Total PSS**, and **Total RSS** after model load and after generation. Add these numbers as a comment in the plan's status tracker (§14 Spike 1 Status).

**Impact:** Not a code fix — a testing/documentation step.

---

## 2. Informational Notes (No Action Required Now)

### 2.1 ℹ️ `@FastNative` on blocking JNI methods

**File:** [InferenceEngineImpl.kt](./app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt) L82–110

All JNI methods are marked `@FastNative`. This prevents GC safepoints during execution. `load()` and `benchModel()` block for seconds, which could cause ANR-adjacent GC stalls on memory-constrained devices.

**Carry forward to Phase 1:** Remove `@FastNative` from `load()` and `benchModel()` when restructuring the engine module.

### 2.2 ℹ️ Debug ABI task-name detection edge case

**File:** [build.gradle.kts](./app/build.gradle.kts) L27–34

The `gradle.startParameter.taskNames.any { it.contains("Release") }` pattern has a minor edge case: running `./gradlew assembleRelease assembleDebug` in one invocation causes both tasks to see "Release" in the task list, so the debug APK also gets arm64-only. Acceptable for a spike, but worth noting.

---

## 3. Changes That Are Correct — No Issues

| File | Change | Verdict |
|:-----|:-------|:-------:|
| [CMakeLists.txt](./app/src/main/cpp/CMakeLists.txt) | `CACHE ... FORCE` on all GGML variables | ✅ Correct — ensures values survive `add_subdirectory(llama.cpp)` |
| [ai_chat.cpp](./app/src/main/cpp/ai_chat.cpp) | `ggml_backend_reg_count() == 0` early-exit with error code 2 | ✅ Excellent defensive check |
| [ai_chat.cpp](./app/src/main/cpp/ai_chat.cpp) | Null guard on `g_context` in `reset_long_term_states()` | ✅ Prevents segfault during error recovery |
| [ai_chat.cpp](./app/src/main/cpp/ai_chat.cpp) | Null checks + nullptr-after-free in `unload()` | ✅ Prevents double-free crashes |
| [InferenceEngine.kt](./app/src/main/java/com/arm/aichat/InferenceEngine.kt) | Descriptive default message for `UnsupportedArchitectureException` | ✅ |
| [InferenceEngineImpl.kt](./app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt) | `catch(Throwable)` instead of `catch(Exception)` in `init{}` | ✅ Critical — catches `UnsatisfiedLinkError` |
| [InferenceEngineImpl.kt](./app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt) | `loadModel()` accepts `Error` and `ModelReady` states for recovery/reload | ✅ Well-structured |
| [InferenceEngineImpl.kt](./app/src/main/java/com/arm/aichat/internal/InferenceEngineImpl.kt) | Distinct error messages for error code 2 vs other codes | ✅ Aids debugging |
| [AndroidManifest.xml](./app/src/main/AndroidManifest.xml) | `android:testOnly="false"` | ✅ Fixes `adb install` without `-t` flag |
| [MainActivity.kt](./app/src/main/java/io/github/premkumar4701/dailytool/MainActivity.kt) | `loadElapsedMs` timing display | ✅ Useful for spike benchmarking |
| [MainActivity.kt](./app/src/main/java/io/github/premkumar4701/dailytool/MainActivity.kt) | `err.message ?: err::class.simpleName` fallback | ✅ Prevents showing "null" |

---

## 4. Fix Priority Summary

| # | Fix | Priority | Effort |
|:-:|:----|:--------:|:------:|
| 1.1 | `_nativeLibLoaded` guard | 🔴 Must fix now | Small (add boolean + 3 guards) |
| 1.2 | `useLegacyPackaging` release strategy | 🔴 Must fix before release (can defer to Phase 1 if too large now) | Medium (CMake + Gradle + 1 C++ guard) |
| 1.3 | `pl=0` → `pl=1` | 🟡 Fix now | Trivial (1 character) |
| 1.4 | `stop_generation_position` | 🟡 Fix now | Trivial (1 line) |
| 1.5 | Memory footprint recording | 🟡 Do on device | Not a code change |
