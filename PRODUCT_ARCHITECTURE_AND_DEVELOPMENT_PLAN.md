# Technical Architecture & Implementation Plan: Offline AI Productivity Toolkit for Android

> [!NOTE]
> **Hardened Architecture Specification (v1.1)**
> Fully incorporates and resolves all critical, significant, and minor findings identified in the [Architecture Review](file:///home/prem/.gemini/antigravity-cli/brain/459fc751-1873-4486-b3cd-9af8e244f259/ARCHITECTURE_REVIEW.md).

---

## 1. Product Overview and Objectives

### 1.1 Executive Summary
The **Offline AI Productivity Toolkit** is a privacy-first, 100% on-device Android application that replaces fragmented utility apps and complex toolbars with a conversational interface. Users attach an image or document, express their intent in everyday natural language, and a local Small Language Model (SLM) translates that intent into deterministic operations executed entirely on-device.

### 1.2 Core Objectives
* **Zero-Knowledge Privacy:** Zero data leaves the device. The app operates with **no `android.permission.INTERNET` declared in the manifest**, creating a mathematically verifiable, OS-enforced air gap.
* **Conversational Simplicity:** Users describe desired outcomes (e.g., *"Make this photo passport-ready for a US visa"*, *"Extract all dollar amounts in Section 3"*). The app infers, orchestrates, and executes the necessary processing steps.
* **Deterministic Reliability:** The local SLM orchestrates but never modifies raw binary files directly. High-level composite skills and low-level tools execute deterministically via hardened Kotlin, OpenCV, and native Android APIs.
* **Accessible Hardware Ceiling:** Optimized for mainstream Android hardware with 6–8 GB RAM, maintaining low thermal impact, controlled KV-cache resident footprint, and zero risk of out-of-memory (OOM) app kills.

---

## 2. Functional and Non-Functional Requirements

### 2.1 Functional Requirements (FR)
* **FR-01 (Session Management):** Users launch single-file sessions in either **Image Studio** or **Document Studio** via the Android Storage Access Framework (SAF). The `Session` model is designed with an extensible domain interface to accommodate multi-file comparison in v1.1.
* **FR-02 (Natural Language Understanding):** On-device SLM parses user instructions and emits strongly-typed JSON schema tool invocations governed by GBNF grammar constraints.
* **FR-03 (Composite Skill Execution):** The app coordinates multi-step domain workflows through deterministic Kotlin-based skills.
* **FR-04 (Image Studio Operations):**
  * Person and clothing segmentation.
  * Clothing color adjustments (HSL/tinting via `ColorMatrixColorFilter`).
  * Background removal and solid-color/image replacement.
  * Classical transformations: crop, arbitrary aspect ratio (1:1, 3:5), custom pixel scaling (e.g., 120×120 px).
  * **Bounded File Size Compression:** Target KB compression using a binary-search quality optimization loop (maximum 7 iterations, $\pm 5\%$ tolerance window) to prevent infinite oscillation.
  * Classical patch-cloning / inpainting for minor blemishes and object removal using OpenCV Navier-Stokes/Telea algorithms.
* **FR-05 (Document Studio Operations & Export Fidelity):**
  * Text extraction from digital PDFs, DOCX, Markdown, and TXT files.
  * Automated fallback to bundled on-device OCR (`PdfRenderer` + ML Kit Latin) for scanned PDFs and photo documents.
  * Sub-millisecond exact keyword/amount/regex search via bundled `io.requery:sqlite-android` with full FTS5 support.
  * Length-aware summarization (single-shot for $\le$ 8 pages; hierarchical chunked summarization for $>$ 8 pages).
  * Contextual "Smart Patch" generation (line/page diffs with one-tap copy).
  * **Defined Export Fidelity Tiers:**
    * *Tier 1 (Plain Text / TXT):* Clean ASCII/UTF-8 stream with normalized whitespace.
    * *Tier 2 (Structured Markdown):* Preserves headers (H1–H4), lists, emphasis, and markdown tables.
    * *Tier 3 (Clean PDF):* Freshly synthesized via Android `PdfDocument`, embedding structured typography, headers, and clean page breaks. (Images are optionally embedded as referenced figures).
* **FR-06 (Review & Approval):** All modifications are rendered to a non-destructive staging preview. Original files are never modified without explicit user approval.
* **FR-07 (Model Delivery & Ingestion):**
  * Play Asset Delivery (`fast-follow` / `on-demand`) unpacks models directly into uncompressed filesystem paths for zero-copy memory mapping (`mmap`).
  * Sideload / SAF import allows importing `.gguf` models on non-Play Store devices (GrapheneOS, AOSP, Fire OS).
  * **Model-Pending Onboarding State:** When models are still downloading or uninitialized, the UI shows a dedicated onboarding screen highlighting capabilities, sample cards, and import controls without crashing or freezing.

### 2.2 Non-Functional Requirements (NFR)
* **NFR-01 (Air-Gapped Privacy):** `android.permission.INTERNET` must **not** exist in `AndroidManifest.xml`.
* **NFR-02 (Memory Budget):** Total resident memory (native + Dalvik heap + KV-cache) must not exceed 2.2 GB on an 8 GB device and 1.7 GB on a 6 GB device during active inference and processing.
* **NFR-03 (Inference Latency):**
  * First-token response time $\le$ 1.5 seconds on baseline ARM Cortex-A78/A710 CPUs.
  * Generation speed $\ge$ 15 tokens/sec for the default 1.5B model on CPU (ARM NEON).
* **NFR-04 (Storage Footprint & R8 Optimization):** Base APK $\le$ 35 MB (achieved via minimal custom OpenCV build and aggressive ProGuard/R8 dead-code stripping). Zero double-copy storage waste during model initialization.
* **NFR-05 (Compatibility):** Minimum SDK 26 (Android 8.0 Oreo), Target SDK 35 (Android 15). Baseline execution target is 64-bit ARM (`arm64-v8a`).
* **NFR-06 (Accessibility - a11y):** All UI components adhere to WCAG 2.1 AA standards: minimum 48dp touch targets, TalkBack support with descriptive `contentDescription` for image previews, before/after comparison sliders, and dynamic refinement chips.

---

## 3. MVP Scope and Future Roadmap

```
+---------------------------------------------------------------------------------+
|                                 RELEASE ROADMAP                                 |
+------------------------------------+--------------------------------------------+
| MVP (v1.0) - Core Foundation       | Future Roadmap (v1.1+)                     |
+------------------------------------+--------------------------------------------+
| * Strictly single-file sessions    | * Multi-document comparison & clause diff  |
| * Tier 1 SLM (1.5B Qwen 2.5 GGUF)  | * Tier 2 SLM (3B) multi-pack support       |
| * llama.cpp CPU (NEON baseline)    | * Hardware-probed Vulkan GPU acceleration  |
| * Bundled ML Kit Latin OCR         | * Batch image processing queue             |
| * LiteRT Selfie Multiclass Segmenter | * Multi-language OCR extensions (CJK/Deva) |
| * Android Canvas / OpenCV Minimal  | * Custom user-defined macro skills         |
| * PAD fast-follow + SAF import     | * Voice input (offline Whisper.tflite)     |
| * Native SAX DOCX parser           | * Table-aware PDF structural extraction    |
+------------------------------------+--------------------------------------------+
```

---

## 4. User Journeys and UX Workflows

### 4.1 Unified Adaptive Workspace Layout
The application uses a unified MVI state pattern powering an **Adaptive Dual-Mode Screen**:
1. **Pinned Active File Bar (Top):** Shows a compact thumbnail, file name, file size, and quick-action menu (Close Session, Export, Revert to Original).
2. **Chat-Timeline Stream (Center):** Conversational bubbles displaying user queries, SLM rationale, and interactive **Result Cards**.
3. **Studio Inspection Sheet (Expandable):** Tapping any result card slides up an expanded full-screen viewer featuring:
   * **Image Studio:** Interactive Before/After split slider, zoom/pan canvas, and parameter refinement chips.
   * **Document Studio:** Side-by-side diff viewer with one-tap "Copy Patch" and "Export Clean Document" actions.

```
+--------------------------------------------------------+
| [Thumbnail] contract_draft.pdf (1.2 MB)    [Save] [X]  | <- Pinned Active File Bar
+--------------------------------------------------------+
| User: "Find all amounts over $5,000 and summarize."    |
|                                                        |
| Assistant: "Found 3 matching clauses. Summary below:"  |
| +----------------------------------------------------+ |
| | [Result Card: Smart Patch & Summary]               | |
| | Clause 4.2: $15,000 (Retainer)                     | |
| | Clause 9.1: $8,500 (Milestone 2)                   | |
| | [Tap to View Full Diff]  [Copy All]  [Export PDF]  | | <- Shared MVI State
| +----------------------------------------------------+ |
|                                                        |
| Suggestions: [Export as Markdown] [Summarize Sec 9]    | <- Refinement Chips (48dp)
+--------------------------------------------------------+
| [ Type an instruction...                          ] [>]|
+--------------------------------------------------------+
```

### 4.2 Workflow & Error Recovery Lifecycle
```mermaid
flowchart TD
    A[User Enters Prompt] --> B[SLM Parses Intent & Parameters]
    B --> C{SLM JSON Valid & Verified?}
    C -- "Syntax or Schema Failure" --> D{Retry Count < 1?}
    D -- "Yes" --> E[Adjust Temperature & Re-run Parse]
    E --> B
    D -- "No" --> F[Emit SkillExecutionResult.Unrecoverable & Ask User in Chat]
    C -- "Valid Tool Call" --> G{Is Instruction Ambiguous?}
    G -- "Critical Ambiguity" --> H[Prompt User for Clarification in Chat]
    H --> A
    G -- "Standard Defaults or Explicit" --> I[Acquire Concurrency Mutex]
    I --> J[Execute Skill in Staging Sandbox]
    J --> K{Execution Success?}
    K -- "Partial Failure / Missing Face/Body" --> L[Rollback to Last Safe Snapshot & Return PartialFailure]
    K -- "Success" --> M[Generate Staging Preview]
    L --> N[Render Informative Error Card with Manual Adjustment Tools]
    M --> O[Render Inline Result Card with Refinement Chips]
    O --> P{User Decision}
    P -- "Refine" --> J
    P -- "Approve" --> Q[Persist via SAF / MediaStore]
    P -- "Discard" --> R[Revert Staging Preview]
```

---

## 5. Technical Feasibility Assessment

| Component | Technical Viability | Feasibility Assessment & Risk Mitigation |
| :--- | :--- | :--- |
| **Air-Gap Privacy** | **High** | Omitting `INTERNET` completely blocks network sockets. Model delivered via Play Asset Delivery or local SAF import. |
| **Local SLM (1.5B)** | **High** | Qwen 2.5-1.5B Instruct (Q4_K_M) takes ~940 MB weights + ~300 MB KV cache. ARM NEON delivers ~18–25 tok/s. Safely fits in 1.7 GB budget. |
| **Double-Gated Validation**| **High** | GBNF grammar mathematically restricts output syntax; Kotlin `SkillValidator` verifies semantics, enum bounds, and numerical ranges. |
| **Offline OCR** | **High** | Bundled ML Kit Latin Text Recognition runs 100% offline. `PdfRenderer` extracts pages without C++ bloat. |
| **DOCX Extraction** | **High** | Native streaming SAX XML extraction parses `word/document.xml` using built-in Android `XmlPullParser`. Zero MB overhead. |
| **SQLite FTS5** | **High** | Bundling `io.requery:sqlite-android` guarantees FTS5 availability across all Android versions, eliminating OEM SQLite inconsistencies. |
| **Object Inpainting** | **High** | Custom minimal OpenCV build (only `photo` and `imgproc`) delivers fast Telea/Navier-Stokes inpainting while keeping `.so` size under 8 MB. |

---

## 6. Recommended Models, Libraries, and Licensing

### 6.1 Machine Learning Models

| Model | Purpose | Size / Format | Runtime Engine | License |
| :--- | :--- | :--- | :--- | :--- |
| **Qwen 2.5-1.5B-Instruct** | Default Brain (Tool caller & reasoning) | ~940 MB (Q4_K_M GGUF) | llama.cpp (JNI) | **Apache 2.0** (Permissive commercial) |
| **Qwen 2.5-3B-Instruct** | Optional Advanced Brain (Rich Doc Q&A) | ~1.95 GB (Q4_K_M GGUF) | llama.cpp (JNI) | **Tongyi Qianwen License Agreement** (Free commercial use up to 100M MAU) |
| **Selfie Multiclass (256x256)** | Person & clothing segmentation | ~15.6 MB (.tflite) | LiteRT runtime (CPU baseline) | **Apache 2.0** |
| **ML Kit Text Recognition (Bundled)** | Offline OCR for scanned docs | ~10 MB (Bundled AAR) | ML Kit On-Device | **Google APIs Terms of Service** (Bundled, 100% offline) |

### 6.2 Core Libraries & Frameworks

| Library | Version / Source | Purpose | License |
| :--- | :--- | :--- | :--- |
| **llama.cpp** | Native Git Submodule | Native on-device GGUF inference & GBNF grammar parser | MIT |
| **LiteRT (TFLite)** | `com.google.ai.edge.litert` (Phase 1 migration from Spike 3 `tasks-vision`) | Lightweight on-device `.tflite` inference without Google telemetry transport | Apache 2.0 |
| **OpenCV Minimal** | Custom Build (4.10.0) | Stripped build with only `photo` (inpaint) and `imgproc` (~7 MB) | Apache 2.0 |
| **Play Asset Delivery** | `com.google.android.play:asset-delivery:2.2.2` | Fast-follow model delivery with real filesystem paths | Google Play Core |
| **SQLite Android** | `io.requery:sqlite-android:3.45.0` | Guaranteed FTS5 full-text indexing across all API levels | Apache 2.0 |
| **Jetpack Compose** | 2024.10+ BOM | Declarative UI, split workspace, before/after slider | Apache 2.0 |
| **Apache PDFBox-Android** | `com.tom-roush:pdfbox-android:2.0.27.0` | Digital PDF text extraction and metadata parsing | Apache 2.0 |
| **Android XmlPullParser** | Built-in Android SDK | Lightweight streaming DOCX extraction from `word/document.xml` | Android Public SDK |

---

## 7. High-Level Architecture & Model Lifecycle

### 7.1 Architecture Layers

```
+-----------------------------------------------------------------------------------+
|                                PRESENTATION LAYER                                 |
|  [Pinned File Header]    [Chat Timeline (Compose)]    [Studio Inspection Sheet]   |
+-----------------------------------------+-----------------------------------------+
                                          | Intent / Action
                                          v
+-----------------------------------------------------------------------------------+
|                                 DOMAIN LAYER                                      |
|                             SessionStateHolder (MVI)                              |
|                                         |                                         |
|                 +-----------------------+-----------------------+                 |
|                 v                                               v                 |
|     [SLM Brain & Tool Caller]                        [Skills Orchestrator]        |
|     * LlmEngine Interface                            * PassportPhotoSkill         |
|     * GBNF Grammar Generator                         * DocumentSummarySkill       |
|     * Kotlin SkillValidator                          * SmartPatchSkill            |
+-----------------+-----------------------------------------------+-----------------+
                  | Invocations                                   | Execution
                  v                                               v
+-----------------------------------------------------------------------------------+
|                               DATA & EXECUTION LAYER                              |
|  +--------------------+  +----------------------+  +---------------------------+  |
|  |    LlmEngine       |  |  Image Engine        |  |  Document Engine          |  |
|  |  * LlamaCppEngine  |  |  * LiteRT (.tflite)    |  |  * PdfRenderer + ML Kit   |  |
|  |  * Native mmap     |  |  * Android Canvas    |  |  * PDFBox-Android         |  |
|  |  * ARM NEON CPU    |  |  * Minimal OpenCV    |  |  * Streaming DOCX Parser  |  |
|  +--------------------+  +----------------------+  +---------------------------+  |
+-----------------------------------------------------------------------------------+
```

### 7.2 Model Delivery & Initialization Lifecycle
```mermaid
flowchart TD
    A["App Startup"] --> B{"Model Available Locally?"}
    B -- "Yes (PAD unpacked)" --> C["Direct POSIX path via getPackLocation()"]
    B -- "Yes (SAF imported)" --> D["Internal storage path context.filesDir"]
    B -- "No (PAD downloading)" --> E["Show Model-Pending UI with Live Progress"]
    B -- "No (No Play Store)" --> F["Show SAF Model Import Prompt"]
    E --> G["PAD OnComplete Callback"]
    G --> C
    F --> H["User Selects .gguf File"]
    H --> I["SHA-256 Checksum Validation"]
    I -- "Pass" --> D
    I -- "Fail" --> J["Show Corrupt File Error & Retry"]
    C --> K["Zero-Copy mmap() -> LlamaCppEngine.init()"]
    D --> K
    K --> L["Model Ready -> Unlock Full Studio Capabilities"]
```

---

## 8. Module Breakdown and Responsibilities

```
:app
 ├── :core:common          -> Dispatchers, Result types, Logger, SkillExecutionResult
 ├── :core:designsystem    -> Compose theme, tokens, Slider, DiffViewer, PinnedBar, a11y utils
 ├── :core:storage         -> SAF handlers, Scoped Storage, CacheManager, requery SQLite/FTS5
 ├── :core:modeldelivery   -> Play Asset Delivery manager, SAF .gguf importer, SHA-256 verifier
 ├── :engine:llm           -> LlmEngine interface, LlamaCppEngine (JNI), GBNF grammar builder
 ├── :engine:image         -> LiteRT Multiclass segmenter, Minimal OpenCV inpainter, Canvas transformer
 ├── :engine:document      -> PDFBox extractor, PdfRenderer OCR bridge, SAX DOCX extractor, Clean PDF exporter
 ├── :domain:skills        -> SkillRegistry, PassportPhotoSkill, GarmentRecolorSkill, SmartPatchSkill
 └── :feature:studio       -> StudioViewModel, ChatScreen, InspectionSheet, SessionManager
```

---

## 9. SLM, Skills, and Tools Architecture

### 9.1 The Tri-Tier Execution Model
1. **Brain (`LlmEngine`):** Employs the Qwen 2.5-1.5B model configured with a strict system prompt and GBNF grammar. Emits single-action or composite tool calls.
2. **Double-Gated Semantic Validation (`SkillValidator`):** Validates raw JSON output against typed Kotlin data classes. Rejects invalid hex colors, out-of-bounds dimensions, or illegal parameter values before any tool runs.
3. **Skills (`domain:skills`):** Deterministic Kotlin pipelines executing atomic tools with automatic snapshotting for clean rollbacks upon failure.

### 9.2 Error Recovery & Result Contract
```kotlin
sealed interface SkillExecutionResult<out T> {
    data class Success<T>(val data: T, val summary: String) : SkillExecutionResult<T>
    
    data class PartialFailure(
        val rollbackState: Any?,
        val reason: String,
        val recoveryAction: RecoveryAction
    ) : SkillExecutionResult<Nothing>
    
    data class Unrecoverable(val cause: Throwable, val userMessage: String) : SkillExecutionResult<Nothing>
}

enum class RecoveryAction {
    PROMPT_USER_FOR_PARAMS,
    MANUAL_CROP_FALLBACK,
    RETRY_INFERENCE_ONCE
}
```

### 9.3 System Prompt Specification

```text
[SYSTEM PREAMBLE]
You are Antigravity Brain, an offline personal productivity orchestrator for Android.
Your job is to understand user requests regarding the currently attached file and select the single best skill or tool to execute.

[CONSTRAINTS]
1. You must ALWAYS respond with a single valid JSON object matching the requested tool schema.
2. Never output conversational prose, explanations, or markdown outside the JSON block.
3. If an instruction is missing non-critical parameters, apply the standard default values.
4. If an instruction is critically ambiguous (e.g., "remove everything"), call the "ask_clarification" tool.

[AVAILABLE SKILLS]
- skill_create_passport_photo(background_color: string, aspect_ratio: string, target_width_px: int, target_height_px: int, max_file_size_kb: int)
- skill_recolor_garment(target_color: string)
- skill_remove_background(replacement_color: string, replacement_image_id: string?)
- skill_inpaint_blemish(bounding_box: [int, int, int, int])
- skill_summarize_document(depth: "brief" | "detailed", focus_section: string?)
- skill_search_document(query: string, search_type: "exact" | "regex")
- skill_create_smart_patch(target_paragraph: int, replacement_text: string)
- tool_ask_clarification(question: string, options: string[])

[FEW-SHOT EXAMPLES]
User: "Make this photo passport size for US visa"
Assistant: {"skill": "skill_create_passport_photo", "parameters": {"background_color": "white", "aspect_ratio": "1:1", "target_width_px": 600, "target_height_px": 600, "max_file_size_kb": 240}}

User: "Change my shirt color to navy blue"
Assistant: {"skill": "skill_recolor_garment", "parameters": {"target_color": "#000080"}}

User: "Find references to $10,000"
Assistant: {"skill": "skill_search_document", "parameters": {"query": "$10,000", "search_type": "exact"}}
```

---

## 10. Image-Processing Pipeline

```mermaid
flowchart LR
    A[Input Image via SAF] --> B[Load to ARGB_8888 Bitmap]
    B --> C{Skill Invoked}
    C -- "Passport / Background" --> D[LiteRT Selfie Multiclass]
    D --> E[Generate Alpha Mask]
    E --> F[Canvas Composite with Color/Image]
    C -- "Clothing Recolor" --> D
    D --> G[Isolate Garment Mask]
    G --> H[Apply ColorMatrixColorFilter HSL Tint]
    C -- "Blemish / Object" --> I[Mark ROI Mask]
    I --> J[Minimal OpenCV Navier-Stokes Inpaint]
    F --> K[Canvas Center Crop / Aspect Ratio]
    H --> K
    J --> K
    K --> L[Binary Search Compression Loop Max 7 Iters]
    L --> M[Render Staging Preview]
```

* **Binary-Search Compression Algorithm:** Iteratively tests JPEG quality factor between $Q_{min}=20$ and $Q_{max}=95$. Calculates file size against target KB ($\pm 5\%$). Terminates in $\le 7$ iterations to eliminate quality hunting.

---

## 11. Document-Processing Pipeline

```mermaid
flowchart TD
    A[Input Document via SAF] --> B{Detect File MimeType}
    B -- "TXT / Markdown" --> C[Direct Kotlin File Stream Read]
    B -- "DOCX" --> D[Streaming SAX Parser word/document.xml]
    B -- "PDF" --> E[PDFBox-Android Digital Extraction]
    E --> F{Extracted Text > 30 chars/page?}
    F -- "Yes (Digital PDF)" --> G[Aggregate Page Text]
    F -- "No (Scanned PDF)" --> H[PdfRenderer Page Render to Bitmap]
    H --> I[Bundled ML Kit Latin OCR Process]
    I --> G
    C --> J[Index into requery SQLite FTS5 Table]
    D --> J
    G --> J
    J --> K{Query Type}
    K -- "Find / Match / Regex" --> L[SQLite FTS5 Query -> Instant Match List]
    K -- "Summarize / Explain (< 8 pages)" --> M[Feed Directly into LlmEngine Context]
    K -- "Summarize (> 8 pages)" --> N[Chunk Document -> Sequential Hierarchical Summary]
```

---

## 12. Local Data and Model-Management Strategy

### 12.1 Concurrency Control & KV-Cache Management
* **Structured Concurrency Guard:** The SLM and image pipeline share a Kotlin coroutine `Mutex`.
* **KV-Cache Resident Memory Policy:**
  * During routine chat turns, the 2048-token KV-cache is preserved (~300 MB resident native RAM) to avoid prompt re-evaluation penalties.
  * If a high-resolution image ($>8$ MP) is being processed, the app dynamically triggers `LlamaCppEngine.evictKvCache()`, lowering native RAM by ~300 MB to grant the image pipeline headroom, rebuilding the cache on the subsequent text turn.

---

## 13. Performance and Device Requirements

| Metric | Target Specification (6 GB RAM Baseline) | Target Specification (8 GB RAM Advanced) |
| :--- | :--- | :--- |
| **SoC Baseline** | Snapdragon 778G / Dimensity 900 or newer | Snapdragon 8 Gen 1+ / Dimensity 8200+ |
| **CPU Architecture** | ARMv8.2-A with NEON & DotProd support | ARMv9 with NEON & FP16 vectorization |
| **SLM Load Time** | $< 2.0$ seconds via `mmap` | $< 1.2$ seconds via `mmap` |
| **Generation Speed**| 15–20 tokens/sec (CPU NEON) | 25–35 tokens/sec (CPU NEON) |
| **Peak Resident RAM**| **$\le 1.7$ GB** (940MB weights + 300MB KV + 200MB heap + 250MB image buffers) | **$\le 2.2$ GB** native + heap |

---

## 14. Implementation Milestones & Early Technical Spikes

### 📍 Live Implementation Status Tracker
* **Project Directory:** `/home/prem/Prem/Android/DailyTool` (Git initialized, AGP 9.5.2, Kotlin 2.2.10, Target SDK 37, Min SDK 28)
* **Current Focus:** **Phase 0 — Spike 4 (SQLite FTS5 Verification)** *(Spike 3 verified on physical hardware; APK size & transitive manifest conflicts flagged for Phase 1)*
* **Spike 1 Status:** ✅ **Complete & Verified**
  * Built successfully via `./gradlew assembleDebug assembleRelease` with CMake 4.1.2 + NDK 30 and verified `./gradlew testDebugUnitTest`.
  * Configured build-type-aware native packaging: debug builds (`arm64-v8a`, `x86_64`) use dynamic ARM NEON / KleidiAI CPU variant plugins (`useLegacyPackaging = true`), while release builds (`arm64-v8a` only) statically link GGML (`armv8.2-a+dotprod` + KleidiAI) with `useLegacyPackaging = false` (32 MB release APK, within the 35 MB NFR-04 budget).
  * Fixed `__android_log_is_loggable` NDK compilation error for API 28 in `logging.h`.
  * Updated `LlamaCppEngine` to use `AiChat.getInferenceEngine(context)` and fixed benchmark parameter `pl = 1`.
  * Corrected token stop calculation in `ai_chat.cpp` to prevent token double-counting, and added defensive null/backend checks in `load()`, `unload()`, and `reset_long_term_states()`.
  * Hardened `InferenceEngineImpl` with `_nativeLibLoaded` JNI guards (`loadModel()`, `cleanUp()`, `destroy()`), `Throwable` capture in `init{}`, and `Error`/`ModelReady` reload recovery.
  * Implemented progressive 64 KB SAF streaming with linear progress bar, `loadElapsedMs` cold-start timing, and `android:testOnly="false"` in `MainActivity.kt` / `AndroidManifest.xml`.
  * Automatic `setSystemPrompt` invocation wired upon model load.
  * *Pending follow-up:* In-app `MemoryTelemetry` (`Total PSS`, `Native Heap`, `PrivateDirty`, `SharedClean`, `/proc/self/status` `VmRSS`/`RssAnon`/`RssFile`) is integrated in the UI and captured during Spike 2 release verification on Redmi Note 10 Lite (see Spike 2 below).
* **Spike 2 Status:** ✅ **Complete & Verified on Physical Hardware**
  * Added `:ai_model_pack` (`com.android.asset-pack`, `packName = "ai_models"`, `deliveryType = "fast-follow"`) with committed 4096-byte `pad_mmap_probe.bin` and gitignored drop-in `.gguf` support (`noCompress += listOf("gguf", "bin")`).
  * Integrated `com.google.android.play:asset-delivery:2.2.2` + `asset-delivery-ktx:2.2.2` and verified merged debug/release manifests contain **no** `android.permission.INTERNET` (NFR-01 preserved).
  * Implemented `ModelDeliveryManager` interface, `PadModelDeliveryManager`, `PadPackInspector`, `SafModelImporter`, and separated models (`PadPackInspection`, `PadDeliveryState`).
  * Added native `verifyPosixMmapNative` (`open` + `fstat` + `mmap(PROT_READ, MAP_PRIVATE)` + `munmap`) in `ai_chat.cpp`, exposed via `InferenceEngine` / `LlmEngine` / `LlamaCppEngine` with separated `MmapProbeResult` model.
  * Refactored `MainActivity.kt` into modular UI components under `ui/spikelab/` (`SpikeLabScreen`, `SpikeTab`, `StatusCard`, `PadStatusSection`, `MemoryTelemetryCard`) and separated `telemetry/` (`MemoryTelemetryCollector`, `MemoryTelemetry`, `ProcStatusParser`, `MemoryTelemetrySnapshot`, `ProcStatusMemory`).
  * Verified unit tests (`./gradlew :app:testDebugUnitTest --rerun-tasks assembleDebug`: 7/7 passed across `PadPackInspectorTest`, `MmapProbeResultTest`, `ProcStatusParserTest`, `ExampleUnitTest`) and AAB builds (`./gradlew bundleDebug bundleRelease`).
  * Verified end-to-end on physical hardware (`Redmi Note 10 Lite`, Android 13, 3598 MB RAM) via `bundletool 1.18.3` `--local-testing`:
    * Probe-only (`bundleDebug`, `pad_mmap_probe.bin`): `Fetch Pack` resolved `STORAGE_FILES` POSIX path (`/data/data/io.github.premkumar4701.dailytool/files/assetpacks/ai_models/1/1/assets`), and `Verify POSIX mmap()` passed (`4096 bytes`, `169 us`, `Magic header: PADMMAP1`).
    * Full `.gguf` (`bundleRelease`, `qwen2.5-1.5b-instruct-q3_k_m.gguf`, `924455968 bytes` / 881 MB): `Verify POSIX mmap()` passed (`3327 us`, `Magic header: GGUF\x03\x00\x00\x00`), `Load PAD .gguf` loaded via PAD zero-copy in `4682 ms`, and prompt generation succeeded.
    * Live `MemoryTelemetry` on Redmi Note 10 Lite: baseline `Total PSS 81.2 MB` / `VmRSS 120.6 MB`; post-load `Total PSS 1511.7 MB` / `VmRSS 1535.5 MB` (`Anon 774.2`, `File 759.8`); post-generation `Total PSS 1533.1 MB` / `VmRSS 1535.7 MB` (`HWM 1563.6 MB`, `Anon 780.9`, `File 752.4`).
  * *Known `bundleDebug` limitation:* On `bundleDebug` + `bundletool --local-testing`, `Verify POSIX mmap()` passed on the `.gguf` (`2583 us`), but `Load PAD .gguf` failed with `No GGML compute backends loaded from .../lib/arm64` because `bundletool` split APKs set `extractNativeLibs=false` on device while debug builds use `DAILYTOOL_DYNAMIC_BACKENDS=ON` (`ggml_backend_load_all_from_path`). Release AAB (`bundleRelease`, static GGML) is unaffected.
* **Spike 3 Status:** ✅ **Passed on latency; real-photo check done (4 photos, debug build)**
  * Prototyped with `com.google.mediapipe:tasks-vision:1.3.0` and `selfie_multiclass_256x256.tflite` (`16,371,837` bytes / ~15.61 MiB) in `app/src/main/assets/` with `"tflite"` in `androidResources.noCompress`. (Replacing `tasks-vision` with plain LiteRT and moving `.tflite` out of the base APK are queued in Phase 1.)
  * Stripped transitive `INTERNET`, `ACCESS_NETWORK_STATE`, and `com.google.android.datatransport` telemetry components pulled in by `tasks-core:1.3.0` using `tools:node="remove"` in `AndroidManifest.xml`, and added `VerifyNoInternetPermissionTask` in `app/build.gradle.kts` to fail release builds if `android.permission.INTERNET` ever appears in the merged release manifest.
  * Implemented `ImageSegmenterEngine` / `MediaPipeImageSegmenter` (512 px proxy segmentation with class-0 confidence alpha feathering), `CanvasTransformTool` (EXIF decode, Skia `PorterDuff` `SRC_IN` + `DST_OVER` compositing, center-crop + scale, bounded $\le 7$-iteration binary-search JPEG compression, and `MediaStore` export to `Pictures/spike3_output/`), `SkillExecutionResult`, `PassportPhotoSkill`, `SyntheticPortraitGenerator`, and `PassportSpikeSection`.
  * Verified JVM unit tests (`./gradlew :app:testDebugUnitTest`: 15/15 passed) and builds (`assembleDebug`, `assembleRelease` with `verifyReleaseNoInternetPermission` passing).
  * **Hardware validation (`Redmi Note 10 Lite`, Android 13, 3598 MB RAM):**
    * Synthetic 12 MP (`4000x3000`) benchmark (`<= 240 KB`, CPU): Cold `786 ms` (`init=198ms`), Warm `497 ms`; standalone post-run `Total PSS 260.4 MB`, `VmRSS 285.8 MB`, peak `VmHWM 354.9 MB`.
    * **GPU delegate dropped:** failed on Adreno 618 with `MediaPipeException: Expected buffer size 393216 got: 786432` (`tasks-vision` 1.3.0 buffer-size bug); **CPU is the production default**.
    * Real-photo sanity check (4 portraits in `Images/DailyTool/`, `debug` build, `<= 240 KB`, CPU, all EXIF upright, all exported to `Pictures/spike3_output/`): `SimpleStraight.jpg` (`640x427`, cold `561 ms` / warm `242 ms`, `51.3 KB @ Q=95`, 1 iter), `WithSpecsSideAngle.jpg` (`640x960`, cold `556 ms` / warm `290 ms`, `70.9 KB @ Q=95`, 1 iter), `Large size.jpg` (`3149x4724` 14.88 MP, cold `1013 ms` / warm `756 ms`, `75.5 KB @ Q=95`, 1 iter), `IMG_20240325_190947461.MP.jpg` (`3000x4000` 12.00 MP, cold `1169 ms` / warm `924 ms`, `58.3 KB @ Q=95`, 1 iter).
    * Tight-budget stress check on `IMG_20240325_190947461.MP.jpg` (12.00 MP, `<= 30 KB` target, CPU): converged in `6` binary-search iterations to `29.4 KB @ Q=82` (`1224 ms` total, `23 ms` JPEG search); unreachable targets fall back cleanly to `qMin=20` with `withinTargetBudget = false`.
  * **Release APK size delta & NFR-04 conflict:** `app-release-unsigned.apk` grew from `32,901,143` bytes (31.38 MiB) to `71,298,386` bytes (68.00 MiB), a **`+38,397,243` byte (+36.62 MiB)** increase (`libmediapipe_tasks_jni.so` 16.56 MB + `selfie_multiclass_256x256.tflite` 16.37 MB + unminified DEX deps ~5.46 MB).
* **Spike 4 Status:** ⚪ Up Next (SQLite FTS5 Verification)

---

### Phase 0: Early Technical Spikes (Weeks 1–2)
* [x] **Spike 1 (llama.cpp on 6 GB Android):** Compile llama.cpp JNI with ARM NEON. Benchmark Qwen 2.5-1.5B GGUF cold-start, resident memory footprint, and token latency on physical hardware.
* [x] **Spike 2 (Play Asset Delivery `mmap`):** Verify `AssetPackManager.getPackLocation()` returns a valid POSIX path that `mmap` can read directly with zero memory copying.
* [x] **Spike 3 (End-to-End Passport Skill):** Chain MediaPipe segmentation $\rightarrow$ Canvas background replace $\rightarrow$ crop $\rightarrow$ binary-search JPEG compress. Verify latency $< 2.0$s on a 12 MP photo.
* [ ] **Spike 4 (SQLite FTS5 Verification):** Verify `io.requery:sqlite-android` bundles FTS5 cleanly on API 26 through 35 with sub-millisecond query execution.

### Phase 1: Core Framework & Engine (Weeks 3–5)
* [ ] Replace `com.google.mediapipe:tasks-vision` with plain LiteRT (`com.google.ai.edge.litert`) for segmentation (first Phase 1 task).
* [ ] Move `selfie_multiclass_256x256.tflite` out of the base APK into `:ai_model_pack` (PAD) / SAF storage.
* [ ] Enable R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) and re-time release builds on physical hardware.
* [ ] Redefine NFR-04 (base APK size vs. Play download size), since the plan's own native components (`llama` ~32 MB + minimal OpenCV ~7 MB + bundled ML Kit ~10 MB) already exceed 35 MB.
* [ ] Reconcile Min/Target SDK between NFR-05 (Min 26 / Target 35) and the live project tracker (Min 28 / Target 37).
* [ ] Set up clean multi-module Gradle architecture with R8 configuration.
* [ ] Implement `LlmEngine` interface and `LlamaCppEngine` JNI bridge.
* [ ] Implement GBNF grammar generator and Kotlin `SkillValidator`.
* [ ] Build model delivery module (PAD listener + SAF file importer with SHA-256 validation).

### Phase 2: Studio Tools & Pipelines (Weeks 6–8)
* [ ] Implement `engine:image` (LiteRT segmentation, Canvas compositing, minimal OpenCV inpainting).
* [ ] Implement `engine:document` (PDFBox-Android, `PdfRenderer` + bundled ML Kit OCR bridge, SAX DOCX extractor, requery SQLite FTS5 indexer).
* [ ] Assemble `domain:skills` with `SkillExecutionResult` error handling.

### Phase 3: Adaptive UI & Session Management (Weeks 9–11)
* [ ] Build Compose design system (Pinned header, Chat stream, Result Cards, a11y 48dp targets).
* [ ] Build expandable Studio Inspection Sheet with Before/After split slider.
* [ ] Implement unified MVI session state machine with Undo/Redo stack.
* [ ] Build Model-Pending onboarding screen for active downloads.

### Phase 4: Hardening, Benchmarking & Launch (Weeks 12–14)
* [ ] Profile memory with Android Studio Profiler (verify peak RAM $\le 1.7$ GB).
* [ ] Strict privacy audit: verify zero network sockets via OS packet inspection.
* [ ] Finalize documentation and release APK.

---

## 15. Testing Strategy

1. **Deterministic Unit Tests:** Unit test all Skills with mocked tools to ensure parameter extraction maps correctly to tool inputs.
2. **Grammar & Validator Tests:** Test GBNF parser against edge cases (missing parameters, out-of-range dimensions, unsupported colors) to ensure `SkillValidator` catches semantic errors and triggers retry.
3. **Pipeline Instrumentation Tests:**
   * Test PDF extraction with digital PDFs, corrupted PDFs, and image-only scanned PDFs.
   * Test DOCX extraction against complex files containing tables, headers, and tracked changes.
   * Verify bundled ML Kit OCR accuracy against benchmark receipt and contract images.
4. **Accessibility Tests:** Automated Espresso/Compose a11y checks ensuring all interactive elements have 48dp touch targets and descriptive TalkBack labels.
5. **Memory & Leak Testing:** Run continuous 10-turn editing sessions on a physical 6 GB device using LeakCanary and Android Studio Memory Profiler.

---

## 16. Risks, Limitations, and Alternative Approaches

| Risk | Severity | Mitigation / Alternative Approach |
| :--- | :--- | :--- |
| **OpenCV Binary Bloat** | High | Compile custom minimal OpenCV with only `photo` and `imgproc` modules enabled, stripping C++ symbols to reduce `.so` from 50 MB to $<8$ MB. |
| **DOCX Layout Complexity** | Medium | The native streaming SAX parser focuses on extracting structured body text, headers, and table cells for FTS5 indexing and generative export, avoiding complex binary DOCX rewriting. |
| **Vulkan GPU Driver Inconsistencies** | High | Vulkan is strictly optional. CPU with ARM NEON is the stable default baseline. Vulkan is enabled only after an explicit device compatibility benchmark passes. |
| **Scanned Multi-Page PDF Memory Spike** | Medium | `PdfRenderer` renders one page at a time into a reused `Bitmap` buffer, runs OCR, appends text, and recycles the bitmap before rendering the next page. |
| **Transitive Google Telemetry / `INTERNET` Dependencies** | High | Google AARs (`mediapipe:tasks-core` via `datatransport`, and potentially bundled ML Kit dependencies) can pull `android.permission.INTERNET` and telemetry services into the merged manifest. Mitigate by migrating segmentation to plain LiteRT, stripping network permissions/services with `tools:node="remove"`, and enforcing `VerifyNoInternetPermissionTask` on every release build. |

---

## 17. Development Tasks for Coding Agents

### Epic 1: Model Engine & Inference (`:engine:llm`)
* **Task 1.1:** Set up CMake and Android NDK build scripts to compile `llama.cpp` for `arm64-v8a` with ARM NEON and FP16 flags. Include R8 proguard rules.
* **Task 1.2:** Write JNI wrapper functions (`nativeInit`, `nativeGenerateWithGrammar`, `nativeEvictKvCache`, `nativeRelease`).
* **Task 1.3:** Implement `LlmEngine` interface and `LlamaCppEngine` Kotlin class with thread-safe Mutex and flow streaming.
* **Task 1.4:** Build GBNF grammar generator utility that converts Kotlin `@Serializable` data class schemas into valid GBNF grammar strings.
* **Task 1.5:** Implement `SkillValidator` to enforce range checks, allowed enum values, and color string verification on parsed JSON.

### Epic 2: Model Delivery & Storage (`:core:modeldelivery`, `:core:storage`)
* **Task 2.1:** Implement `PlayAssetDeliveryManager` listening to `fast-follow` download states using Android Play Core.
* **Task 2.2:** Build `SafModelImporter` allowing users to select a `.gguf` file via `ActivityResultContracts.OpenDocument`, copying it with SHA-256 integrity verification.
* **Task 2.3:** Implement `SessionCacheManager` managing staging directories in `cacheDir` and handling non-destructive file saving via SAF `CreateDocument`.
* **Task 2.4:** Integrate `io.requery:sqlite-android` and configure Room database with FTS5 virtual tables.

### Epic 3: Image Studio Tools (`:engine:image`, `:domain:skills`)
* **Task 3.1:** Integrate plain LiteRT (`com.google.ai.edge.litert`) image segmentation using the Selfie Multiclass TFLite model (loaded via PAD / SAF storage).
* **Task 3.2:** Implement `CanvasTransformTool` for background compositing, aspect ratio cropping (1:1, 3:5), and scaling.
* **Task 3.3:** Compile minimal OpenCV Android `.so` (photo + imgproc) and implement `OpenCvInpaintingTool` for classical patch-cloning.
* **Task 3.4:** Implement `PassportPhotoSkill` orchestrating segmentation, background color fill, cropping, and binary-search JPEG compression (max 7 iters), plus production quality/geometry rules:
  * Head-aware crop using the `hair` and `face-skin` segmentation classes (target head ~50–69% of frame height with headroom margin above hair; naive center crop currently cuts heads).
  * Keep only the largest connected foreground region to eliminate stray background island artifacts.
  * Warn when the detected face is too small or not frontal.
* **Task 3.5:** Implement `GarmentRecolorSkill` isolating clothing mask and applying HSL shift via `ColorMatrixColorFilter`.

### Epic 4: Document Studio Tools (`:engine:document`, `:domain:skills`)
* **Task 4.1:** Build `SaxDocxExtractor` using Android `XmlPullParser` to stream text, headers, and tables from `word/document.xml`.
* **Task 4.2:** Integrate `PDFBox-Android` for native digital text and metadata extraction.
* **Task 4.3:** Build `PdfRendererOcrBridge` rendering individual PDF pages to Bitmaps and passing them to bundled `MlKitTextRecognition`.
* **Task 4.4:** Implement `DocumentSummarySkill` managing single-shot summarization and hierarchical chunking for documents $>8$ pages.
* **Task 4.5:** Implement `SmartPatchSkill` generating contextual diffs and one-tap copyable replacement text blocks.

### Epic 5: Presentation & Workspace UI (`:feature:studio`)
* **Task 5.1:** Build `StudioViewModel` implementing the unified MVI state machine (`SessionState`, `ActiveFile`, `HistoryStack`, `PendingPreview`) with `SkillExecutionResult` error handling.
* **Task 5.2:** Build `ModelPendingScreen` displaying download progress, sample capability cards, and SAF import button.
* **Task 5.3:** Implement `PinnedFileHeader` Compose component showing active file thumbnail, file details, and action menu.
* **Task 5.4:** Build `ChatTimeline` displaying user messages, assistant rationale, and interactive `ResultCard` components with 48dp a11y targets.
* **Task 5.5:** Implement expandable `StudioInspectionSheet` featuring an interactive Before/After split comparison slider for images and side-by-side diff view for documents.
