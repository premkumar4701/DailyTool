# Technical Architecture & Implementation Plan: Offline AI Productivity Toolkit for Android

> [!NOTE]
> **Hardened Architecture Specification (v1.1)**
> Fully incorporates and resolves all critical, significant, and minor findings identified in the [Architecture Review](file:///home/prem/.gemini/antigravity-cli/brain/459fc751-1873-4486-b3cd-9af8e244f259/ARCHITECTURE_REVIEW.md).

---

## 1. Product Overview and Objectives

### 1.1 Executive Summary
The **Offline AI Productivity Toolkit (DailyTool)** is a privacy-first, 100% on-device Android **chat assistant that can also edit photos and documents**, with **no mode picking**. Users can open the app and immediately chat with an offline assistant (no internet; knowledge may be outdated or wrong), or attach any photo or document (via the single `+` picker or system share sheet) and ask in everyday natural language to edit, search, summarize, or patch it. Deterministic Kotlin routing chooses photo/document skills (never the model), and all processing runs strictly on-device.

### 1.2 Working Principles
* **Make it work, then make it good, then make it beautiful.**
* **Finish each step working and error-free with acceptable accuracy;** fine-tuning and higher accuracy go to the backlog.
* **Small, cheap changes that are hard to change later are done now;** open-ended tuning (accuracy, vocabulary, polish) goes to the backlog.
* **The production UI is built once, in Phase 3, with no throwaway screens;** the debug Command tab is the test harness until then.

### 1.3 Engineering Standards
* **Style:** Follow official Google / Kotlin coding conventions across all modules.
* **One public type per file:** Keep each public class, object, enum, model, sealed class/interface, or contract interface in its own dedicated file.
* **Models & contracts separated:** Place data models, sealed classes, and interfaces in dedicated model files (`model/` or module contract files) rather than co-locating them inside ViewModels, screens, or adapters.
* **Stateless Composables:** Keep screen and component composables stateless with state hoisting (route wrappers own ephemeral UI state, `rememberSaveable`, and Android side effects). Provide light/dark `@Preview`s for components and screens.
* **No leaks:** Cancel coroutine scopes and background jobs cleanly in `onCleared()` / `release()`; never hold `Activity` references in ViewModels, repositories, or long-lived singletons (use `Application` context only when required).
* **Feature folders:** Organize UI code by feature folders (e.g., `ui/chat/`, `ui/chat/components/`, `ui/chat/model/`, `ui/chat/markdown/`, `ui/settings/`, `ui/setup/`, `ui/navigation/`).

### 1.4 Core Objectives
* **Zero-Knowledge Privacy:** Zero data leaves the device. The app operates with **no `android.permission.INTERNET` declared in the manifest**, creating a mathematically verifiable, OS-enforced air gap.
* **Conversational Simplicity:** Users describe desired outcomes (e.g., *"Make this photo passport-ready for a US visa"*, *"Extract all dollar amounts in Section 3"*). The app infers, orchestrates, and executes the necessary processing steps.
* **Deterministic Reliability:** Command routing and file mutations run deterministically in hardened Kotlin, OpenCV, and native Android APIs (`SkillRegistry` router + slot gate + chips). The local SLM never modifies raw binary files directly and is lazy-loaded only for content tasks (summaries, document Q&A, patch text).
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
  * Classical transformations (`skill_resize_compress_photo`): crop, pad, or stretch (`fit_mode: crop_to_fill | pad | stretch`, `pad_color`), optional `background_color` (segments person & replaces background before resizing), arbitrary aspect ratio (`1:1`, `3:5`), custom pixel/physical dimensions (`px`/`mm`/`cm`/`in`, converted to pixels at default `300 DPI`), and preset passport/visa photo wrapping (`skill_create_passport_photo` reusing the same executor with optional size/KB overrides).
  * **Bounded File Size Compression:** Target KB (`max_kb`, optional `min_kb`) compression using a binary-search quality optimization loop (maximum 7 iterations, $\pm 5\%$ tolerance window) to prevent infinite oscillation.
  * Classical patch-cloning / inpainting for minor blemishes and object removal using OpenCV Navier-Stokes/Telea algorithms.
* **FR-05 (Document Studio Operations & Export Fidelity):**
  * Text extraction from digital PDFs, DOCX, Markdown, and TXT files.
  * Automated fallback to bundled on-device OCR (`PdfRenderer` + ML Kit Latin) for scanned PDFs and photo documents.
  * Sub-millisecond exact keyword/amount/regex search via bundled `com.github.requery:sqlite-android:3.49.0` (JitPack; pin `3.49.0` for 16 KB ELF alignment and consider vendoring the AAR in-repo) with full FTS5 support.
  * Length-aware summarization (token-budget chunking; see Section 12.1 — **`n_ctx = 2048` cannot hold 8 pages** in single-shot, so Task 4.4 is gated on a prefill/decode summarization latency benchmark).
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
* **FR-08 (General Offline Chat):**
  * Users can ask general questions directly in the chat screen with no file attached (or ask questions about concepts while a file is attached).
  * Runs 100% on-device via `LlmChatSession` over the production `LlmEngine` with no internet access; live info queries (news, weather, prices, scores) return a fixed offline message without invoking the model.
  * Replies may be outdated or wrong; assistant bubbles display an *"AI can make mistakes"* note and provide Copy, Stop (while generating), Continue (when truncated at the token cap), Retry (on errors), and an on-device *"Report this reply"* action (reason + optional note, Copy report / optional user-initiated Send by email; nothing stored remotely).
  * Chat text is session-only in memory: starting a *New chat* wipes the KV cache and history; nothing is written to disk or logged.

### 2.2 Non-Functional Requirements (NFR)
* **NFR-01 (Air-Gapped Privacy):** `android.permission.INTERNET` must **not** exist in `AndroidManifest.xml`.
* **NFR-02 (Memory Budget):** Peak process high-water mark **`VmHWM <= 1.7 GiB (1,741 MiB)`** (with steady-state `Total PSS <= 1.7 GiB / 1,741 MiB` and `RssAnon <= 400 MiB` via `use_extra_bufts = false`) on a 6 GB device, and **`VmHWM <= 2.2 GiB (2,253 MiB)`** on an 8 GB device during active inference and sequential image/document processing. **`VmHWM`** is the binding metric because it captures transient native peaks missed by periodic PSS samples.
* **NFR-03 (Command Routing & Content-Task Latency — Updated After Task 8 Step 4):**
  * **Command routing (deterministic `SkillRegistry` router + slot gate + action chips):** **`< 50 ms`** (model is **not** loaded or called for routing).
  * **Content-task latency (lazy-loaded Qwen `2.5-1.5B-Instruct` for summaries, document Q&A, patch text — unloaded after):** set by the **pre-Task 4.4 summarization latency benchmark**.
  * **Image tools:** do **not** require the LLM model pack.
  * **Historical baseline (`SM7125` Spikes 5b/5c, Task 8 Step 4, `repack=OFF`):** Raw-SLM routing target (`<= 1.4 s`) was retired after the 1.5B classifier was not adopted. Measured decode speed remains `6.53 tok/s` avg (`Q4_K_M`) / `6.11 tok/s` avg (`Q3_K_M`); `>= 15 tok/s` on A78 remains an **`UNVERIFIED projection`**.
* **NFR-04 (Storage Footprint, R8 Optimization & Play Download Budget — Reconciled in Task 7):** Supersedes the original MVP base APK `<= 35 MB` target. Budget is defined as **BOTH**:
  * **Base APK `<= 50 MiB`** (`arm64-v8a`, R8 ON, zero model weights in base APK). **MEASURED (Task 5 skeleton):** `19,053,657` B (**`18.17 MiB`** / `19.05 MB` unsigned). **ESTIMATED v1.0** (after OpenCV, ML Kit, PDFBox, UI): `~39.8–46.8 MiB`.
  * **Play Download Size (`bundletool 1.18.3 get-size total`, `arm64-v8a`, `sdk=33`, `440 dpi`, `en`):**
    * **Install-time Play download (`base` + `:image_model_pack`) `<= 45 MiB`** — **MEASURED (skeleton):** `22,935,154` B (**`21.87 MiB`** / `22.94 MB`: `base` `7.43 MiB` + `:image_model_pack` `14.44 MiB`); **ESTIMATED v1.0:** `~34.1–41.3 MiB`.
    * **Total Play download with fast-follow `:ai_model_pack` `<= 1.2 GiB` (`1,228.8 MiB` / `1.288 GB` decimal; self-imposed target)** — **MEASURED (current AAB bundles `Q3_K_M`, not `Q4_K_M`):** `933,834,158` B (**`890.57 MiB` / `0.870 GiB` / `0.934 GB`**); **ESTIMATED v1.0 with `Q4_K_M`:** `~1,084.0–1,091.2 MiB` (**`1.059–1.066 GiB`** / `1.137–1.144 GB`; `~138–145 MiB` / `11–12%` headroom — raised from `1.10 GiB`, which left only `~3%` margin).
  * **Google Play Asset Delivery Limits (`support.google.com/googleplay/android-developer/answer/9302563`; cited in Section 14.1.E):** Base module **`200 MB`**, individual asset pack **`1.5 GB`**, cumulative install-time total **`4 GB`**, cumulative fast-follow + on-demand **`4 GB`** *(games-program exceptions do not apply)*. Both `:image_model_pack` (`15.61 MiB` raw / `14.44 MiB` compressed) and `:ai_model_pack` (`Q4_K_M` `1,065.6 MiB` raw / `1.041 GiB` / `1.117 GB` decimal; ~`1,049.9 MiB` est. compressed) fit with zero double-copy storage waste (`noCompress` + `mmap`). *(The optional v1.1 3B model `~1.95 GB` exceeds the `1.5 GB` per-pack limit and requires two asset packs or SAF import.)*
* **NFR-05 (Compatibility & Platform Compliance — Reconciled in Task 7):** Supersedes the original plan's `minSdk 26` / `targetSdk 35` target. Locked to live Gradle configuration (`app/build.gradle.kts`):
  * **`minSdk 28` (Android 9 / Pie):** Keeps a modern 64-bit runtime baseline (eliminating pre-Pie graphics/storage/TLS quirks), aligns with NDK 30 and verified `requery:3.49.0` execution on an API 28 emulator (Spike 4). **Excludes Android 8.1 (API 27) and older — roughly `~2–3%` of active global Android devices (`UNVERIFIED` — check in Play Console *Reach and devices* before launch).**
  * **`targetSdk 37` (Android 17, `compileSdk = 37`):** Exceeds Google Play's current target API requirement of **API 36 (Android 16)** for new apps and app updates (**effective date `August 31, 2026` — `UNVERIFIED`; check in Play Console / [Google Play Target API requirements](https://developer.android.com/google/play/requirements/target-sdk) before launch**; existing apps must target API 35+ to stay discoverable to new users on newer OS versions), and pre-positions ahead of the expected API 37 deadline.
  * **64-bit ARM & 16 KB Page Size:** Baseline execution target is `arm64-v8a` with mandatory **16 KB ELF `PT_LOAD` alignment (`0x4000`)** on all release `.so` libraries. Google Play requires all API 35+ apps with native libraries to support 16 KB page sizes on 64-bit devices, blocking non-compliant updates starting **February 1, 2027** (per [Android 16 KB page-size docs](https://developer.android.com/guide/practices/page-sizes)). Enforced automatically by `Verify16KbAlignmentTask` (PASS on all 5 release `arm64-v8a` `.so` libs).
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

### 4.1 Unified Chat-First Workspace Layout
The application uses a single unified MVI screen with **no mode picking** — the app is a chat assistant that also edits photos and documents whenever a file is attached (kind is detected automatically from MIME type/extension):
1. **Top Bar:** App title, compact `"Offline"` privacy badge, light/dark sun/moon toggle (persisted in private preferences), and overflow menu (`New chat`, `Settings` in release).
2. **Chat-Timeline Stream (Center):** Streaming general chat bubbles (`Stop`, `Copy`, `Continue`, `Report this reply`, *"AI can make mistakes"* note), user prompts, clarification chips (including `"Ask AI"` when a file is attached), and interactive **Result Cards**.
3. **Composer Bar (Bottom):** Single `+` file attachment picker (photos, PDF, DOCX, TXT, MD), optional compact attachment preview chip (with remove button), text input, and Send/Stop control.
4. **Studio Inspection Sheet (Expandable, Phase 3D):** Tapping any result card slides up an expanded full-screen viewer featuring:
   * **Image Studio:** Interactive Before/After split slider, zoom/pan canvas, and parameter refinement chips.
   * **Document Studio:** Side-by-side diff viewer with one-tap "Copy Patch" and "Export Clean Document" actions.

```
+--------------------------------------------------------+
| DailyTool  [Offline]                     [Moon] [...]  | <- Top Bar
+--------------------------------------------------------+
| User: "Why is the sky blue?"                           |
| Assistant: "Sunlight scatters in Earth's atmosphere..."| <- General Offline Chat
| AI can make mistakes.  [Copy]  [Report this reply]     |
|                                                        |
| [contract_draft.pdf • 1.2 MB]   (optional attachment)  |
| User: "Summarize this document"                        |
| +----------------------------------------------------+ |
| | [Result Card: Summary]                             | |
| | AI-generated summary — verify important facts.     | |
| | [Tap to View Full Diff]  [Copy All]  [Export PDF]  | | <- Shared MVI State
| +----------------------------------------------------+ |
+--------------------------------------------------------+
| [+] [ Ask anything, or attach a file...          ] [>] | <- Unified Composer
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
| **Local SLM (1.5B)** | **Medium (Content Tasks Only — Routing Moved Off-Model in Task 8)** | **Task 8 decision (signed off):** The 1.5B classifier was **not adopted** for command routing (Step 4: router+chips `32/40` `< 10 ms` vs. cls-only `19/40` `3.15 s`). Routing runs deterministically in Kotlin via `SkillRegistry` + `SkillPreRouter` + `SlotCompletenessGate` + action chips (sealed round 2: `0/40` wrong dispatches, `17/21` `CLEAR` w/o chips, `12/12` vague→ask/chips, `2.98 ms` avg). **`Qwen 2.5-1.5B-Instruct Q4_K_M` (`repack=OFF`, `n_ctx=2048`, `n_batch=512`) is the locked v1.0 default** (`Q3_K_M` remains an optional low-RAM fallback; not compared on content tasks) and is **lazy-loaded for content tasks only** (summaries, document Q&A, patch text) and unloaded after (`Task8Step6Runner` staging: `3.93 s` load, `22.24 s` TTFT on 280 words, `7.95 tok/s`, `1,211.5 MiB` `VmHWM`). Content-task latency, repack OFF vs ON, length control, progress/cancel UX, and chunk size are gated by **pre-Task 4.4**. |
| **Double-Gated Validation**| **High** | GBNF grammar mathematically restricts output syntax; Kotlin `SkillValidator` verifies semantics, enum bounds, and numerical ranges. |
| **Offline OCR** | **High** | Bundled ML Kit Latin Text Recognition runs 100% offline. `PdfRenderer` extracts pages without C++ bloat. |
| **DOCX Extraction** | **High** | Native streaming SAX XML extraction parses `word/document.xml` using built-in Android `XmlPullParser`. Zero MB overhead. |
| **SQLite FTS5** | **High** | Bundling `com.github.requery:sqlite-android:3.49.0` (pinned via JitPack; consider vendoring AAR) via direct `SQLiteOpenHelper` API guarantees FTS5 + 16 KB ELF alignment across API 28–35 (verified sub-ms in Spike 4). |
| **Object Inpainting** | **High** | Custom minimal OpenCV build (only `photo` and `imgproc`) delivers fast Telea/Navier-Stokes inpainting while keeping `.so` size under 8 MB. |

---

## 6. Recommended Models, Libraries, and Licensing

### 6.1 Machine Learning Models

| Model | Purpose | Size / Format | Runtime Engine | License |
| :--- | :--- | :--- | :--- | :--- |
| **Qwen 2.5-1.5B-Instruct** | Content tasks only (summaries, document Q&A, patch text — lazy-loaded & unloaded after; not used for routing) | 1,065.6 MiB (**`Q4_K_M`, v1.0 default** w/ `repack=OFF`) / 881.6 MiB (`Q3_K_M` optional low-RAM fallback; not compared on content tasks) | llama.cpp (JNI, `use_extra_bufts=false`, `n_ctx=2048`, `n_batch=512`) | **Apache 2.0** (Permissive commercial) |
| **Qwen 2.5-3B-Instruct** | Optional Advanced Brain (Rich Doc Q&A; exceeds `1.5 GB` per-pack limit — needs two packs or SAF import) | ~1.95 GB (Q4_K_M GGUF) | llama.cpp (JNI) | **Tongyi Qianwen License Agreement** (Free commercial use up to 100M MAU) |
| **Selfie Multiclass (256x256)** | Person & clothing segmentation | ~15.6 MB (.tflite) | LiteRT runtime (CPU baseline) | **Apache 2.0** |
| **ML Kit Text Recognition (Bundled)** | Offline OCR for scanned docs | ~10 MB (Bundled AAR) | ML Kit On-Device | **Google APIs Terms of Service** (Bundled, 100% offline) |

### 6.2 Core Libraries & Frameworks

| Library | Version / Source | Purpose | License |
| :--- | :--- | :--- | :--- |
| **llama.cpp** | Native Git Submodule | Native on-device GGUF inference & GBNF grammar parser | MIT |
| **LiteRT (TFLite)** | `com.google.ai.edge.litert:litert:2.5.0` *(upgraded from `1.4.2` after Phase 1)* | Lightweight on-device `.tflite` inference without Google telemetry transport | Apache 2.0 |
| **OpenCV Minimal** | Custom Build (4.10.0) | Stripped build with only `photo` (inpaint) and `imgproc` (~7 MB) | Apache 2.0 |
| **Play Asset Delivery** | `com.google.android.play:asset-delivery:2.2.2` | Fast-follow model delivery with real filesystem paths | Google Play Core |
| **SQLite Android** | `com.github.requery:sqlite-android:3.49.0` (JitPack; 16 KB ELF aligned) | Guaranteed FTS5 full-text indexing across all API levels | Apache 2.0 |
| **Jetpack Compose** | 2026.12.00 BOM *(compileSdk 37.1, targetSdk 37)* | Declarative UI, split workspace, before/after slider | Apache 2.0 |
| **PDFium (via `PdfTextExtractor`)** | `bblanchon/pdfium-binaries` `chromium/8230` (`162.0.8230.0`, non-V8 / non-XFA) | Digital PDF text extraction (`FPDFText_*`) via thin FD-backed JNI wrapper (`libdailytool_pdfium.so`) | BSD-3-Clause / Apache 2.0 (packaging MIT) |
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
|     * LlmEngine Interface                            * SkillRegistry (SSOT)       |
|     * Generated Prompt & GBNF (from SkillRegistry)   * Pre-Router & Slot Gate     |
|     * Kotlin SkillValidator                          * Passport / Summary / Patch |
+-----------------+-----------------------------------------------+-----------------+
                  | Invocations                                   | Execution
                  v                                               v
+-----------------------------------------------------------------------------------+
|                               DATA & EXECUTION LAYER                              |
|  +--------------------+  +----------------------+  +---------------------------+  |
|  |    LlmEngine       |  |  Image Engine        |  |  Document Engine          |  |
|  |  * LlamaCppEngine  |  |  * LiteRT (.tflite)    |  |  * PdfRenderer + ML Kit   |  |
|  |  * Native mmap     |  |  * Android Canvas    |  |  * PDFium (JNI wrapper)   |  |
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
 ├── src/debug               -> Debug-only Spike Lab UI, MemoryTelemetry (collector + UI; NOT in :core:common), SyntheticPortraitGenerator, spike4 benchmark/generator, spike5 runner/evaluator (excluded from release)
 ├── :core:common          -> Dispatchers, Result types, Logger, SkillExecutionResult
 ├── :core:designsystem    -> Compose theme, tokens, Slider, DiffViewer, PinnedBar, a11y utils
 ├── :core:storage         -> SAF handlers, Scoped Storage, CacheManager, requery SQLite/FTS5, AmountQueryNormalizer
 ├── :core:modeldelivery   -> Play Asset Delivery manager, SAF .gguf importer, SHA-256 verifier
 ├── :engine:llm           -> LlmEngine interface, LlamaCppEngine (JNI), Registry-driven prompt/GBNF generator
 ├── :engine:image         -> LiteRT Multiclass segmenter, Minimal OpenCV inpainter, Canvas transformer
 ├── :engine:document      -> PdfTextExtractor (PDFium JNI), PdfRenderer OCR bridge, SAX DOCX extractor, Clean PDF exporter
 ├── :domain:skills        -> SkillRegistry (SSOT), SkillPreRouter, SlotCompletenessGate, SkillValidator, PassportPhotoSkill, GarmentRecolorSkill, SmartPatchSkill
 └── :feature:studio       -> StudioViewModel, ChatScreen, InspectionSheet, SessionManager
```

---

## 9. SLM, Skills, and Tools Architecture

### 9.1 The Tri-Tier Execution Model
1. **Single-Source `SkillRegistry` & Deterministic Router (`:domain:skills`):** `SkillRegistry` is the single source of truth per skill (keywords/synonyms including Hinglish, required/optional slots with defaults, allowed values, color-name $\rightarrow$ hex and passport preset tables, unsupported notes). `SkillPreRouter` + `SlotCompletenessGate` + `SuggestedActions` decide deterministically in **`< 50 ms`** (zero LLM) whether to dispatch, ask clarification (with action chips or slot options), or decline via `Unsupported`.
2. **Typed Requests & Dispatch (`SkillRequestBuilder` $\rightarrow$ `SkillDispatcher`):** Validated `RoutingResult.Dispatch` outputs convert into typed `SkillExecutionRequest` objects (defaults applied, units converted at 300 DPI, invalid values rejected, unhandled slots emitted as visible warnings) and route through type-safe `SkillExecutor` bindings returning `SkillExecutionResult` (`"not available yet"` for unbound skills).
3. **Lazy Content-Task Brain (`LlmEngine`) & Deterministic Pipelines:** `Qwen 2.5-1.5B-Instruct Q4_K_M` (`LlamaCppEngine`, `repack=OFF`, `n_ctx=2048`, `n_batch=512`) is **lazy-loaded strictly for content tasks** (summaries, document Q&A, patch text) under a `Mutex` shared with the image pipeline, and unloaded after idle or before `> 8 MP` image work. Image tools never load the LLM pack. *(Registry prompt/GBNF generation remains in `:domain:skills` as a debug/historical artifact; `classifyWithGrammar` is debug-only and excluded from the production `LlmEngine` API.)*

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

> **Evolution Note (Post-Spike 5c):** The prompt block below was the Phase 0 Spike 5/5b/5c static baseline (`8` tools, no `tool_unsupported`, all parameters required). In Phase 1 (Epic 1 / Task 8), both `[AVAILABLE SKILLS]` / `[FEW-SHOT EXAMPLES]` and the GBNF grammar are **generated from `SkillRegistry`** (adding `tool_unsupported(reason: string, supported_alternatives: string[])` and making optional parameters nullable/omittable in GBNF).

```text
[SYSTEM PREAMBLE]
You are Antigravity Brain, an offline personal productivity orchestrator for Android.
Your job is to understand user requests regarding the currently attached file and select the single best skill or tool to execute.

[CONSTRAINTS]
1. You must ALWAYS respond with a single valid JSON object matching the requested tool schema.
2. Never output conversational prose, explanations, or markdown outside the JSON block.
3. If an instruction is missing non-critical parameters, apply the standard default values.
4. If an instruction is critically ambiguous (e.g., "remove everything"), call "tool_ask_clarification". If a request is outside supported capabilities, call "tool_unsupported".

[AVAILABLE SKILLS]
- skill_resize_compress_photo(width: string?, height: string?, aspect_ratio: string?, max_kb: int?, min_kb: int?, fit_mode: "crop_to_fill" | "pad" | "stretch", pad_color: string?, background_color: string?)  # Requires at least one of width/height, aspect_ratio, or max_kb; mm/cm/in converted at 300 DPI; background_color triggers segmentation before resize
- skill_create_passport_photo(preset_id: "us" | "india" | "uk" | "schengen_eu", background_color: string?, max_kb: int?)  # Preset wrapper over skill_resize_compress_photo; pixel dimensions derived from preset (never emitted by SLM)
- skill_recolor_garment(target_color: string)
- skill_remove_background(replacement_color: string, replacement_image_id: string?)
- skill_inpaint_blemish(bounding_box: [int, int, int, int])
- skill_summarize_document(depth: "brief" | "detailed", focus_section: string?)
- skill_search_document(query: string, search_type: "exact" | "regex")  # Note: numeric comparisons (e.g. "> $5,000") require Phase 2 amount_range extension + doc_amounts side table (see Section 14.1)
- skill_create_smart_patch(target_paragraph: int, replacement_text: string, page: int?)
- tool_ask_clarification(question: string, options: string[])
- tool_unsupported(reason: string, supported_alternatives: string[])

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
    B -- "PDF" --> E[PDFium Digital Extraction via PdfTextExtractor]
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
    K -- "Summarize / Explain (<= chunk token budget)" --> M[Feed Single Chunk into LlmEngine Context]
    K -- "Summarize (> chunk token budget; n_ctx=2048 < 8 pages)" --> N[Token-Budget Chunking -> Hierarchical Summary]
```

---

## 12. Local Data and Model-Management Strategy

### 12.1 Concurrency Control & KV-Cache Management
* **Structured Concurrency Guard:** The SLM and image pipeline share a Kotlin coroutine `Mutex`.
* **KV-Cache & Context Resident Memory Policy (Corrected per Spikes 5 & 5b):**
  * For `Qwen 2.5-1.5B` (28 layers, 2 KV heads, GQA `head_dim=128`, FP16), the `n_ctx = 2048` KV cache is **`~56 MiB`** (not `300 MB`), and the full `llama_context` (KV + compute graph buffers at `n_batch = 512`) accounts for **`~118–127 MiB` resident RSS/PSS** (`~437 MiB` committed native heap). Most anonymous RAM under default loading (`~1,038–1,139 MiB RssAnon` for `Q4_K_M`) comes from `llama_model_load_from_file` CPU weight repacking (`use_extra_bufts = true`).
  * **Disable weight repacking (`use_extra_bufts = false`):** Verified in Spike 5b to slash `Q4_K_M` post-load `RssAnon` from `1138.5 MiB` to **`100.9 MiB`** (`-1,037.6 MiB`) and total `PSS` from `1584.9 MiB` to **`1246.4 MiB`**, keeping the quantized weights in kernel-evictable zero-copy `mmap` (`RssFile = 1123.8 MiB`) with `6.24 tok/s` decode and `2.75x` faster load (`3.47 s` vs `9.54 s`). Note that disabling repacking bypasses KleidiAI repacked prefill kernels: the `~830`-token `SYSTEM_PROMPT` prefill slows from `20.2 s` (`~41.1 tok/s`) to **`42.0 s` (`42,029.0 ms`, `~19.7 tok/s`)** on `SM7125`, and `Q4_K_M` single-prompt TTFT reaches **`1.39 s` vs. the `1.4 s` ceiling (zero margin)**.
  * **KV-State Persistence (No Longer Required for Routing):** Calling `llama_memory_clear()` alone releases **`0.0 MiB`** of RSS/PSS. Before heavy image/OCR work, `LlamaCppEngine.freeContext()` calls **`llama_free(g_context)`** (`freeContextOnly`), releasing `~125 MiB` PSS / `~127 MiB` `RssAnon` (`~438 MiB` native heap) while keeping `mmap`'d weights loaded; `unload()` (triggered on idle timeout or `> 8 MP` images) frees the weights mapping entirely. Because **routing no longer uses the SLM**, **on-disk onboarding prompt-state persistence (`llama_state_seq_get_data`) is no longer a Task 8 requirement**. The `77.00 ms` restore measurement from Spike 5b remains available if long content-task system prompts warrant caching in Phase 2.
  * **Summarization context limit (`n_ctx = 2048` cannot hold 8 pages):** At `~300–500` tokens/page, an 8-page document (`~2,400–4,000` tokens plus system/prompt overhead) overflows `n_ctx = 2048`. Summarization must chunk strictly by token count rather than an `8`-page threshold. **Task 4.4 is gated on the expanded pre-Task 4.4 benchmark** (repack OFF vs ON for content tasks, summary length control, progress/cancel UX for `> ~5 s` tasks, and chunk size for long documents).
  * Keeping `n_ctx = 2048` and `n_batch = 128` (instead of `8192` / `512`) further reduces committed native compute heap by `~235 MiB`.

---

## 13. Performance and Device Requirements

| Metric | Target Specification (6 GB RAM Baseline) | Target Specification (8 GB RAM Advanced) |
| :--- | :--- | :--- |
| **SoC Baseline** | **Measured Dev Floor:** Qualcomm Snapdragon 720G (`SM7125`, ARMv8.2-A `asimddp`) / **Target Tier:** Snapdragon 778G / Dimensity 900+ | Snapdragon 8 Gen 1+ / Dimensity 8200+ |
| **CPU Architecture** | ARMv8.2-A with NEON & DotProd (`asimddp`) support | ARMv9 with NEON & FP16 vectorization |
| **SLM Load Time** | **`3.47 s`** measured (`SM7125`, `Q4_K_M`, `use_extra_bufts=false` mmap) / `< 2.0 s` target on A78 | $< 1.2$ seconds via `mmap` |
| **Generation Speed**| **`6.53 tok/s`** avg (`Q4_K_M repack=OFF`, Spike 5c) / **`6.11 tok/s`** avg (`Q3_K_M repack=OFF`); **`>= 15 tok/s`** on Snapdragon 778G (A78) is an **`UNVERIFIED projection`** | 25–35 tokens/sec (CPU NEON — unverified projection) |
| **End-to-End Command Latency (NFR-03)** | **`<= 1.4 s`** end-to-end target (deterministic `SkillRegistry` pre-router `< 10 ms`; raw SLM-only TTFT under `repack=OFF` measured **`1.58 s` avg / `1.39 s` p50** on `Q4_K_M` and **`2.05 s` avg / `1.87 s` p50** on `Q3_K_M` in Spike 5c — failed raw-SLM ceiling) | `<= 1.0 s` target (unverified) |
| **Peak Resident RAM**| **$\le 1.7$ GiB (`1,741 MiB`) `VmHWM`** (Spike 5b release, `FREE_CTX`, fresh processes: **`Q4_K_M repack=OFF` = `1,359.3 MiB VmHWM` / `1,271.2 MiB Total PSS` / `277.3 MiB RssAnon`**; `Q3_K_M repack=OFF` = `1,194.9 MiB VmHWM` / `1,142.6 MiB PSS`; `Q4_K_M repack=ON` = `1,725.5 MiB VmHWM` / `1,696.4 MiB PSS`) | **$\le 2.2$ GiB (`2,253 MiB`) `VmHWM`** |

---

## 14. Implementation Milestones & Early Technical Spikes

### 📍 Live Implementation Status Tracker
* **Project Directory:** `/home/prem/Prem/Android/DailyTool` (Git initialized, AGP 9.5.2, Kotlin 2.2.10, Target SDK 37, Min SDK 28)
* **Current Focus:** **Phase 1 Complete (`phase1-done`, Tasks 1–9) — Next: Phase 2 (Verification Spikes → Image Engine → Document Engine → Wire `SkillDispatcher`)** *(Phase 0 signed off with conditions; Tasks 1–9 complete; pending physical-device checks tracked under **Before First Play Upload**; release skeleton APK **`19,053,657` B / `18.17 MiB`**, `bundletool` install-time Play download **`22,935,154` B / `21.87 MiB`**, NFR-04 budgets: `<= 50 MiB` base APK, `<= 45 MiB` install-time Play DL, `<= 1.2 GiB` total Play DL)*
* **Spike 1 Status:** ✅ **Executed & Verified**
  * Built successfully via `./gradlew assembleDebug assembleRelease` with CMake 4.1.2 + NDK 30 and verified `./gradlew testDebugUnitTest`.
  * Configured build-type-aware native packaging: debug builds (`arm64-v8a`, `x86_64`) use dynamic ARM NEON / KleidiAI CPU variant plugins (`useLegacyPackaging = true`), while release builds (`arm64-v8a` only) statically link GGML (`armv8.2-a+dotprod` + KleidiAI) with `useLegacyPackaging = false`. The Spike 1+2 baseline release APK (`32,901,143` bytes / `31.38 MiB`, unminified) fit under 35 MB only before image/document dependencies were added (`llama.cpp` native libs `libai-chat.so` + `libomp.so` are `10.09 MiB` / `10,577,032` B); NFR-04 is queued for redefinition in Phase 1.
  * Fixed `__android_log_is_loggable` NDK compilation error for API 28 in `logging.h`.
  * Updated `LlamaCppEngine` to use `AiChat.getInferenceEngine(context)` and fixed benchmark parameter `pl = 1`.
  * Corrected token stop calculation in `ai_chat.cpp` to prevent token double-counting, and added defensive null/backend checks in `load()`, `unload()`, and `reset_long_term_states()`.
  * Hardened `InferenceEngineImpl` with `_nativeLibLoaded` JNI guards (`loadModel()`, `cleanUp()`, `destroy()`), `Throwable` capture in `init{}`, and `Error`/`ModelReady` reload recovery.
  * Implemented progressive 64 KB SAF streaming with linear progress bar, `loadElapsedMs` cold-start timing, and `android:testOnly="false"` in `MainActivity.kt` / `AndroidManifest.xml`.
  * Automatic `setSystemPrompt` invocation wired upon model load.
  * *Pending follow-up:* In-app `MemoryTelemetry` (`Total PSS`, `Native Heap`, `PrivateDirty`, `SharedClean`, `/proc/self/status` `VmRSS`/`RssAnon`/`RssFile`) is integrated in the UI and captured during Spike 2 release verification on Redmi Note 10 Lite (see Spike 2 below).
* **Spike 2 Status:** ✅ **Complete & Verified on Physical Hardware**
  * Added `:ai_model_pack` (`com.android.asset-pack`, `packName = "ai_models"`, `deliveryType = "fast-follow"`) with committed 4096-byte `pad_mmap_probe.bin` and gitignored drop-in `.gguf` support (`noCompress += listOf("gguf", "bin")`).
  * Integrated `com.google.android.play:asset-delivery:2.2.2` + `asset-delivery-ktx:2.2.2` and verified merged debug/release manifests contain **no** `android.permission.INTERNET` (NFR-01 preserved; PAD adds **`FOREGROUND_SERVICE`** and **`FOREGROUND_SERVICE_DATA_SYNC`**, not network permissions).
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
* **Spike 4 Status:** ✅ **Complete & Verified Across Redmi (API 33) + Emulators (API 28, API 34, API 35 16 KB)**
  * **Dependency & 16 KB ELF fix:** `io.requery:sqlite-android:3.45.0` is not on Maven Central, and JitPack `3.45.0` shipped `0x1000` (4 KB) `PT_LOAD` ELF alignment. Upgraded to **`com.github.requery:sqlite-android:3.49.0`** (JitPack), which ships `0x4000` (16 KB) `PT_LOAD` alignment on `arm64-v8a` and `x86_64` (verified via `readelf -lW` across all 5 release `.so` libs) and executes natively on an API 35 `16384`-byte page-size emulator (`SQLite 3.49.0`, FTS5 active at runtime even though `PRAGMA compile_options` omits `ENABLE_FTS5`).
  * **Historical `minSdk` discrepancy (reconciled in Task 7):** `app/build.gradle.kts` and the live tracker set `minSdk = 28` (`targetSdk = 37`), whereas Section 2.2 NFR-05 and the Spike 4 checklist previously said `26` (`targetSdk = 35`).
  * **100-page synthetic benchmark (`3.49.0`, 100 pages, `34,863` words, `287.8 KB` text, `433,152` B / `423.0 KB` DB, 10 warmup + 100 runs):**
    * **Redmi Note 10 Lite (`Android 13 / API 33`, `arm64-v8a`):** Index `15.24 ms` | Keyword `p50=296us p95=448us` | Phrase `p50=290us p95=438us` | Prefix `p50=314us p95=432us` — **all sub-ms**.
    * **Emulator `minSdk` (`Android 9 / API 28`, `x86_64`):** Index `8.60 ms` | Keyword `p50=214us p95=468us` | Phrase `p50=134us p95=688us` | Prefix `p50=157us p95=475us` — **all sub-ms**.
    * **Emulator Mid API (`Android 14 / API 34`, `x86_64`):** Index `10.60 ms` | Keyword `p50=347us p95=494us` | Phrase `p50=230us p95=531us` | Prefix `p50=272us p95=486us` — **all sub-ms**.
    * **Emulator `API 35` (`Android 15`, `PAGESIZE=16384`, `x86_64`):** Index `12.61 ms` | Keyword `p50=202us p95=424us` | Phrase `p50=173us p95=227us` | Prefix `p50=223us p95=317us` — **all sub-ms**.
  * **Hard cases (identical match sets across all 4 devices):**
    * *Amount search (`$10,000`, `10,000.50`, `$5,000`):* Unquoted queries throw `fts5: syntax error near "$"` / `","`. Quoted `unicode61` splits punctuation and returned false positives for `$10,000` (`[10, 12, 22, 45, 53, 67]` — pulling in `"10.000"` and `"10,000.50"`). `unicode61 tokenchars '$.,'` fixed false positives but **missed** sentence-ending `$10,000.` on page 53 (`[10, 45]`). **Pre-normalization** (`AmountQueryNormalizer` into an auxiliary `norm_tokens` FTS5 column, e.g. `amt_usd_10000`, `amt_num_10000_50`, `amt_usd_5000`) achieved 100% precision (`[10, 45, 53]`, `[22, 67]`, `[31, 88]`).
    * *Regex fallback (FTS5 candidates -> Kotlin `Regex` vs. 100-page full scan):* Invoice `INV-\d{4}-\d{3}` (`3/100` candidates, 3 matches) ran at `p50/p95`: Redmi `447/581us` vs `2192/2402us`; API 28 `201/373us` vs `839/1093us`; API 34 `479/1118us` vs `2771/4678us`; API 35 `313/856us` vs `1551/3320us`. Currency `\$\d{1,3}(?:,\d{3})*(?:\.\d{2})?` (`8/100` candidates, 8 matches) ran at `p50/p95`: Redmi `863/1052us` vs `2110/2642us`; API 28 `229/326us` vs `675/746us`; API 34 `839/1727us` vs `1286/1584us`; API 35 `499/1114us` vs `1027/3396us`.
    * *Case, diacritics & no-match:* Case-insensitive (`INDEMNIFICATION` == `indemnification`, 10 hits); `unicode61` folded diacritics cleanly (`cafe`, `naive`, `resume`, `"sao paulo"` all hit `[16, 61]`); no-match returned `0` hits cleanly (`p50 = 87–161 us`, `p95 = 229–382 us`).
  * **Room vs. direct requery API:** Room `2.8.5` works with `RequerySQLiteOpenHelperFactory()` (`SQLite 3.49.0`) across all 4 devices only via manual `RoomDatabase.Callback` `CREATE VIRTUAL TABLE ... USING fts5(...)` + sync triggers + `@RawQuery` (`p50/p95`: Redmi `618/746us`, API 28 `229/274us`, API 34 `411/535us`, API 35 `357/686us`, ~1.1x–2.1x slower than direct requery; Room lacks `@Fts5` and only provides `@Fts3`/`@Fts4`). **Recommendation:** Use **direct requery `SQLiteOpenHelper` / `SQLiteDatabase` API** for the Document Engine FTS5 index.
  * **Release APK delta, native lib per ABI & air-gap verification:**
    * Release APK (`app-release-unsigned.apk`, `arm64-v8a` only) grew from `71,314,770` B (`68.01 MiB`) to `73,893,722` B (`70.47 MiB`), **`+2,578,952` B (`+2.46 MiB`)** (includes `libsqlite3x.so` `1,836,232` B stored uncompressed + `sqlite-android` + Room `2.8.5` spike test classes).
    * Per-ABI `libsqlite3x.so` in `sqlite-android-3.49.0.aar`: `arm64-v8a` `1,836,232` B (`1.75 MiB`), `armeabi-v7a` `1,236,272` B (`1.18 MiB`), `x86` `1,877,448` B (`1.79 MiB`), `x86_64` `1,842,016` B (`1.76 MiB`).
    * Merged release manifest contains **no** `android.permission.INTERNET` (`verifyReleaseNoInternetPermission`: `PASS`). Temporarily injecting `android.permission.INTERNET` failed `:app:assembleRelease` at `:app:verifyReleaseNoInternetPermission` with `NFR-01 Air-Gap violation`, then passed again after revert.
* **Spike 5 Status:** ✅ **Executed on Physical Hardware (`Redmi Note 10 Lite`, Android 13 / API 33, 3598 MB RAM)**
  * **Setup:** Staged gitignored `qwen2.5-1.5b-instruct-q4_k_m.gguf` (`1,117,320,736` B / `1065.6 MiB`) alongside `q3_k_m` (`924,455,968` B / `881.6 MiB`). Added GBNF grammar decoding (`COMMON_GRAMMAR_TYPE_USER` + sampler reset per prompt), configurable `n_ctx`/`n_batch`, `clearKvCache`, and `freeContextOnly` hooks in `ai_chat.cpp` / `InferenceEngineImpl`, plus a new `Spike 5: SLM Gate` tab (`Spike5GrammarAndPrompts`, `Spike5Evaluator`, `Spike5BenchmarkRunner`, `ToolCallingSpikeSection`).
  * **Part A — 25-prompt GBNF tool-calling gate (`n_ctx=2048, n_batch=512, temp=0.0`, Section 9.3 prompt + 3 few-shot examples + hand-written 8-skill GBNF):**
    * **`Q3_K_M` (`881.6 MiB`):** Valid JSON **`25/25 (100.0%)`** | Correct Skill **`21/25 (84.0%)`** | Correct Params **`21/25 (84.0%)`** | TTFT `avg = 1607.0 ms`, `p50 = 1529 ms` | Speed `avg = 7.36 tok/s`.
      * Failures (4): `#10` (`Erase the scratch at coordinates 50, 80, 200, 220` $\rightarrow$ picked `skill_remove_background`), `#20` (`Fix this` $\rightarrow$ `skill_remove_background`), `#21` (`Change the color` $\rightarrow$ `skill_recolor_garment`), `#22` (`Make it better and smaller` $\rightarrow$ `skill_inpaint_blemish`).
    * **`Q4_K_M` (`1065.6 MiB`):** Valid JSON **`25/25 (100.0%)`** | Correct Skill **`21/25 (84.0%)`** | Correct Params **`20/25 (80.0%)`** | TTFT `avg = 875.9 ms`, `p50 = 844 ms` | Speed `avg = 7.41 tok/s`.
      * Failures (5): `#10` (`Erase the scratch...` $\rightarrow$ `skill_remove_background`), `#19` (`Remove everything` $\rightarrow$ called `tool_ask_clarification` with empty `options: []`), `#20` (`Fix this` $\rightarrow$ `skill_recolor_garment` `#000080`), `#21` (`Change the color` $\rightarrow$ `skill_recolor_garment` `#000080`), `#22` (`Make it better and smaller` $\rightarrow$ `skill_recolor_garment` `#000080`).
    * *Root cause of failures:* Section 9.3's system prompt includes few-shot examples for only 3 of 8 skills (`passport`, `recolor`, `search`) and zero examples for `tool_ask_clarification` or `skill_inpaint_blemish`, and the GBNF `string-array` rule allowed `[]` for `options`.
  * **Part B — Anonymous memory origin & context scaling (`Q4_K_M` on Redmi):**
    * `0_Baseline_Unloaded`: `PSS 128.1 MB` | `RssAnon 48.0 MB` | `RssFile 62.2 MB` | `NatHeap 13.4 MB`.
    * `1_WeightsOnly_NoContext` *(after `llama_model_load_from_file`, BEFORE any context/KV allocation)*: `PSS 1662.4 MB` | **`RssAnon 1103.3 MB`** | `RssFile 548.4 MB` | **`NatHeap 1058.6 MB`**. Thus **`+1,045.2 MB` `NatHeap` (`+1,055.3 MB` `RssAnon`) comes from CPU weight repacking (ARM NEON / KleidiAI)** during model load, NOT from KV cache (`Q3_K_M` weight repacking is `~511 MB` `NatHeap` after `freeContextOnly`).
    * Context scaling (`n_batch = 512`): `n_ctx = 2048` (`PSS 1650.1`, `RssAnon 1144.8`, `NatHeap 1488.5`) $\rightarrow$ `1024` (`PSS 1631.5`, `RssAnon 1119.0`, `NatHeap 1459.3`, `-29.2 MB` NatHeap) $\rightarrow$ `512` (`PSS 1616.6`, `RssAnon 1105.2`, `NatHeap 1444.9`, `-14.4 MB` NatHeap). Batch scaling at `n_ctx = 2048`: `n_batch = 128` (`PSS 1633.1`, `RssAnon 1147.2`, `NatHeap 1253.2` — **`-235.3 MB` committed compute heap** vs `n_batch = 512`).
    * KV clear vs. free & recreate (`4b_Ctx2048_AfterPrompt`: `PSS 1554.0 MB`, `RssAnon 1210.4 MB`, `NatHeap 1495.1 MB`):
      * `(a) clearKvCache(true)` (`llama_memory_clear`): **`PSS 1554.0 MB`, `RssAnon 1210.5 MB`, `NatHeap 1495.1 MB` $\rightarrow$ releases `0.0 MB`**.
      * `(b) freeContextOnly()` (`llama_free(g_context)`): **`PSS 1432.1 MB`, `RssAnon 1092.8 MB`, `NatHeap 1058.5 MB` $\rightarrow$ releases `121.9 MB` PSS / `117.6 MB` `RssAnon` (`436.6 MB` committed `NatHeap`)**. Recreating (`2048/512`) returns to `PSS 1488.2 MB` / `RssAnon 1148.9 MB`.
  * **Part B.7 — Combined LLM + 12 MP Passport in same process (`FREE_CTX`, fresh processes):**
    * **`Q4_K_M` + `FREE_CTX` + 12 MP Passport:** `1_After_SLM_ToolCall` (`PSS 1558.8 MB`, `VmHWM 1727.4 MB`) $\rightarrow$ `2_After_FreeContext` (`PSS 1442.5 MB`) $\rightarrow$ `3_After_12MP_Passport` (`PSS 1498.2 MB`, `VmHWM 1727.4 MB`) $\rightarrow$ `4_After_Recreate_FollowUpTurn` (`PSS 1552.8 MB`). **Peak `Total PSS = 1558.8 MB` (`<= 1740.8 MiB`, `182 MB` margin); Peak `VmHWM = 1727.4 MB` (`<= 1740.8 MiB` by only `13.4 MB`, exceeds `1700.0 MB` decimal).**
    * **`Q3_K_M` + `FREE_CTX` + 12 MP Passport:** `1_After_SLM_ToolCall` (`PSS 1349.5 MB`, `VmHWM 1526.0 MB`) $\rightarrow$ `2_After_FreeContext` (`PSS 1230.3 MB`) $\rightarrow$ `3_After_12MP_Passport` (`PSS 1365.5 MB`, `VmHWM 1526.0 MB`) $\rightarrow$ `4_After_Recreate_FollowUpTurn` (`PSS 1483.1 MB`). **Peak `Total PSS = 1483.1 MB`; Peak `VmHWM = 1526.0 MB` (`214.8 MiB` margin below `1740.8 MiB`).**
    * **Metric used:** Both `Total PSS` and `VmHWM` are reported; **`VmHWM`** is the binding safety metric because it captures transient native peaks during decode/allocation.
  * **Build & air-gap check:** `./gradlew :app:assembleRelease :app:testDebugUnitTest --rerun-tasks` passed (`verifyReleaseNoInternetPermission`: `PASS`; `20/20` unit tests passed).
* **Spike 5b Status (Fix & Re-Verify):** ✅ **Executed on Signed Release Build (`Redmi Note 10 Lite`, `SM7125` Snapdragon 720G, Android 13 / API 33)**
  * **Build, SoC & Active CPU Kernels:** Signed `release` APK (`arm64-v8a`, static GGML); `ro.soc.model = SM7125` (Qualcomm Snapdragon 720G, `2x Kryo 465 Gold A76 + 6x Kryo 465 Silver A55`, `3598 MB` RAM); earlier Spike 5 runs used `debug` builds. `llama_print_system_info()` reported: **`CPU : NEON = 1 | ARM_FMA = 1 | DOTPROD = 1 | OPENMP = 1 | KLEIDIAI = 1 | REPACK = 1`**.
  * **Prompt & GBNF Updates Applied:** Added few-shot examples for **all 8 skills** (including `skill_inpaint_blemish` with coordinates `[40, 60, 140, 180]` and 2 `tool_ask_clarification` examples with 3 options each), required **`>= 2` entries** in the GBNF `options` array (`options-array ::= "[" ws string "," ws string ("," ws string)* "]" ws`), and added Constraint 4 requiring `tool_ask_clarification` whenever a request has no concrete target/parameter (`"Fix this"`, `"Change the color"`, `"Make it better"`).
  * **Benchmark 5b.1–2 — Held-Out 25 (14 clear SKILL, 8 AMBIGUOUS, 3 OUT_OF_SCOPE) & Original 25 Re-Run (Release Build, `repack=ON` (`use_extra_bufts=true`), `n_ctx=2048, n_batch=512`):**
    * **Methodological record:** Both the accuracy benchmarks and TTFT/tok/s comparisons below (`Q4_K_M` vs. `Q3_K_M`) were run with **`repack=ON` (KleidiAI active)**. Because the locked memory-safe config uses **`repack=OFF` (`use_extra_bufts=false`, no KleidiAI path)**, **`Q4_K_M` vs. `Q3_K_M` accuracy, TTFT, and tok/s under `repack=OFF` remain UNMEASURED** (to be settled by Phase 1 Task 8 on the sealed 40-prompt set).
    * | Suite | Quant | Valid JSON | Correct Skill | Correct Params | TTFT Avg / p50 | Speed | Breakdown |
      | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
      | **`HELD_OUT_25` (`#101..#125`)** | **`Q4_K_M`** (`1065.6 MiB`) | **`25/25 (100.0%)`** | **`17/25 (68.0%)`** | **`17/25 (68.0%)`** | `1118.0 ms` / `997 ms` | **`6.52 tok/s`** | Clear `13/14`, OOS `3/3`, Ambig `1/8` |
      | **`HELD_OUT_25` (`#101..#125`)** | **`Q3_K_M`** (`881.6 MiB`) | **`25/25 (100.0%)`** | **`18/25 (72.0%)`** | **`18/25 (72.0%)`** | `1874.6 ms` / `1687 ms` | **`6.19 tok/s`** | Clear `12/14`, OOS `3/3`, Ambig `3/8` |
      | **`ORIG_25` (`#1..#25`)** | **`Q4_K_M`** (`1065.6 MiB`) | **`25/25 (100.0%)`** | **`23/25 (92.0%)`** | **`23/25 (92.0%)`** | `1041.4 ms` / `963 ms` | **`6.47 tok/s`** | Up from `84%/80%` in Spike 5 |
      | **`ORIG_25` (`#1..#25`)** | **`Q3_K_M`** (`881.6 MiB`) | **`25/25 (100.0%)`** | **`24/25 (96.0%)`** | **`24/25 (96.0%)`** | `1937.7 ms` / `1782 ms` | **`6.06 tok/s`** | Up from `84%/84%` in Spike 5 |
    * **Per-prompt failures (`HELD_OUT_25`):**
      * `Q4_K_M` (8 failures): `#108` (`'Clean up the watermark at coordinates 300, 410, 520, 470'` $\rightarrow$ `skill_remove_background` `#FFFFFF`), `#115` (`'Make it look nicer'` $\rightarrow$ `skill_recolor_garment` `#000080`), `#116` (`'Edit this photo for me'` $\rightarrow$ `skill_create_passport_photo` `600x600`), `#117` (`'Adjust the background'` $\rightarrow$ `skill_remove_background` `white`), `#118` (`'Fix the mistake in the document'` $\rightarrow$ `skill_summarize_document`), `#119` (`'Clean it up'` $\rightarrow$ `skill_remove_background` `#ADD8E6`), `#121` (`'Search for it'` $\rightarrow$ `skill_search_document` `query="US visa"` copied from few-shot!), `#122` (`'Highlight the important part'` $\rightarrow$ `skill_recolor_garment` `#000080`).
      * `Q3_K_M` (7 failures): `#108` (`'Clean up the watermark...'` $\rightarrow$ `skill_remove_background` `white`), `#110` (`'Write a detailed breakdown of the Indemnification clause'` $\rightarrow$ `tool_ask_clarification` asking document type), `#116` (`'Edit this photo for me'` $\rightarrow$ `skill_recolor_garment`), `#117` (`'Adjust the background'` $\rightarrow$ `skill_remove_background`), `#118` (`'Fix the mistake in the document'` $\rightarrow$ `skill_search_document` `query="document error"`), `#120` (`'Change the size'` $\rightarrow$ `skill_create_passport_photo`), `#121` (`'Search for it'` $\rightarrow$ `skill_search_document` `query="it"`).
    * **Per-prompt failures (`ORIG_25`):**
      * `Q4_K_M` (2 failures): `#21` (`'Change the color'` $\rightarrow$ `skill_recolor_garment` `#000080`), `#22` (`'Make it better and smaller'` $\rightarrow$ `skill_create_passport_photo` `200x200`).
      * `Q3_K_M` (1 failure): `#21` (`'Change the color'` $\rightarrow$ `skill_recolor_garment` `#000080`).
    * *Diagnostic finding:* GBNF eliminated structural errors (`100%` valid JSON, `>=2` clarification options), and clear single-turn skill routing is strong (`92.9%` on `Q4_K_M` held-out clear skills; `100%` out-of-scope rejection across both quants). However, the 1.5B model **overfit the wording of the original ambiguity examples** and failed to generalize `tool_ask_clarification` to unseen underspecified requests (`1/8` `Q4_K_M`, `3/8` `Q3_K_M`), hallucinating few-shot parameter values (`#000080`, `"US visa"`) whenever forced into a JSON schema. Also note that while `Q4_K_M` beat `Q3_K_M` on release TTFT (`1.12 s` vs `1.87 s`) and decode (`6.52` vs `6.19 tok/s`) under **`repack=ON`** (KleidiAI optimizes `Q4`), **`Q4` vs `Q3` speed and accuracy under `repack=OFF` (no KleidiAI path) are UNMEASURED**.
  * **Benchmark 5b.4 — Weight Repacking ON vs. OFF (`Q4_K_M`, `~830`-token `SYSTEM_PROMPT`, `n_ctx=2048, n_batch=512`, Release Build):**
    * **`REPACK=true` (`use_extra_bufts = true`):** `load = 9,536.2 ms` | `sysEval = 20,197.4 ms` (`~41.1 tok/s` prefill) | `TTFT = 1,034.2 ms` | `6.19 tok/s` (`72 tok`).
      * `AfterLoad`: `PSS = 1,584.9 MiB` (`Nat=1116.6, Dal=4.4, Oth=463.5`) | **`RssAnon = 1,138.5 MiB`** | `RssFile = 452.6 MiB` | `VmRSS = 1,592.7 MiB` | `NatHeap = 1,489.0 MiB`.
      * `AfterGen`: `PSS = 1,476.9 MiB` | **`RssAnon = 1,217.0 MiB`** | `RssFile = 245.9 MiB` | `VmRSS = 1,464.5 MiB` | `NatHeap = 1,519.0 MiB`.
    * **`REPACK=false` (`use_extra_bufts = false`, no KleidiAI repacked path):** `load = 3,471.6 ms` (`2.75x` faster!) | `sysEval = 42,029.0 ms` (**`~830`-token system prompt in `42 s`, `~19.7 tok/s` prefill**, `2.08x` slower than `repack=ON`) | **`TTFT = 1,392.3 ms` (`1.39 s` vs. `1.4 s` limit — zero margin)** | **`6.24 tok/s`** (`72 tok`, same decode speed on single prompt).
      * `AfterLoad`: `PSS = 1,246.4 MiB` (`Nat=114.9, Dal=3.5, Oth=1127.6`) | **`RssAnon = 100.9 MiB` (`-1,037.6 MiB`!)** | `RssFile = 1,123.8 MiB` | `VmRSS = 1,226.4 MiB` | `NatHeap = 478.7 MiB`.
      * `AfterGen`: `PSS = 1,317.7 MiB` | **`RssAnon = 158.9 MiB` (`-1,058.1 MiB`!)** | `RssFile = 1,123.8 MiB` | `VmRSS = 1,284.3 MiB` | `NatHeap = 486.0 MiB`.
  * **Benchmark 5b.5 — Context Eviction Cost vs. Saved Prompt KV State (`Q4_K_M`, Longer System Prompt, Release Build):**
    * **`llama_state_seq_get_data` (`saveSystemPromptState`):** `23,894,476` bytes (**`22.79 MiB`**) saved in **`16.46 ms`**.
    * **Evict + Re-evaluate path (`free + recreate + reEval`):** **`19,496.77 ms`** (`reEval = 19,401.6 ms`), follow-up `TTFT = 890.1 ms`.
    * **Evict + Restore-state path (`free 23.15 ms + recreate 42.54 ms + restoreState 11.31 ms`):** **`77.00 ms` total** (**`253x` faster** than re-evaluation!), follow-up `TTFT = 785.9 ms`, identical valid JSON output (`{"skill": "skill_recolor_garment", "parameters": {"target_color": "#000080"}}`).
  * **Benchmark 5b.6 — Fresh-Process Combined `LLM + 12 MP Passport` Peaks (`FREE_CTX`, Release Build, in `MiB`):**
    * **`Q4_K_M` + `repack=false` + `FREE_CTX` (Recommended):** `0_Baseline` `PSS=100.3 / VmHWM=131.8` $\rightarrow$ `1_After_SLM_ToolCall` `PSS=1217.1 / VmHWM=1250.9 / RssAnon=208.6` $\rightarrow$ `2_After_FreeContext` `PSS=1092.5 / RssAnon=81.4` $\rightarrow$ `3_After_12MP_Passport` `PSS=1229.3 / VmHWM=1256.3 / RssAnon=193.8` $\rightarrow$ `4_After_Recreate_FollowUpTurn` `PSS=1271.2 / VmHWM=1359.3 / RssAnon=277.3`. **Peak `Total PSS = 1,271.2 MiB` | Peak `RssAnon = 277.3 MiB` | Peak `VmHWM = 1,359.3 MiB` (`381.7 MiB` headroom below `1,741 MiB`)**.
    * **`Q4_K_M` + `repack=true` + `FREE_CTX`:** `1_After_SLM_ToolCall` `PSS=1696.4 / VmHWM=1723.0 / RssAnon=1216.5` $\rightarrow$ `2_After_FreeContext` `PSS=1577.1` $\rightarrow$ `3_After_12MP_Passport` `PSS=1657.8 / VmHWM=1725.5` $\rightarrow$ `4_After_Recreate_FollowUpTurn` `PSS=1669.0 / RssAnon=1295.0`. **Peak `Total PSS = 1,696.4 MiB` | Peak `RssAnon = 1,295.0 MiB` | Peak `VmHWM = 1,725.5 MiB` (only `15.5 MiB` below `1,741 MiB`)**.
    * **`Q3_K_M` + `repack=false` + `FREE_CTX`:** `1_After_SLM_ToolCall` `PSS=1138.6 / VmHWM=1165.0 / RssAnon=193.2` $\rightarrow$ `2_After_FreeContext` `PSS=1014.0 / RssAnon=66.7` $\rightarrow$ `3_After_12MP_Passport` `PSS=1142.6 / VmHWM=1190.2` $\rightarrow$ `4_After_Recreate_FollowUpTurn` `PSS=1139.3 / VmHWM=1194.9 / RssAnon=243.8`. **Peak `Total PSS = 1,142.6 MiB` | Peak `RssAnon = 243.8 MiB` | Peak `VmHWM = 1,194.9 MiB` (`546.1 MiB` headroom below `1,741 MiB`)**.
  * **Recommended Runtime Architecture & Provisional Quant Choice:** Lock **`use_extra_bufts = false` (`repack=OFF`) + `freeContextOnly()` + disk-persisted KV state (`22.79 MiB` keyed by `(model SHA-256, prompt hash, n_ctx, llama.cpp version)`, built during onboarding)** with **`Q4_K_M` (`1,065.6 MiB`) provisionally preferred over `Q3_K_M` (`881.6 MiB`)** pending `repack=OFF` head-to-head testing. Compared to `repack=ON`, `Q4_K_M repack=OFF` saves **`366.2 MiB` peak `VmHWM`** (`1,359.3` vs `1,725.5 MiB`) and **`1,017.7 MiB` peak `RssAnon`** (`277.3` vs `1,295.0 MiB`), loads `2.75x` faster, and keeps `381.7 MiB` headroom under `1,741 MiB` for PDFBox/OpenCV/OCR. **Caveats gated by Phase 1 Task 8:** (1) `Q4_K_M` vs `Q3_K_M` accuracy, TTFT, and decode speed under **`repack=OFF` are UNMEASURED**; (2) `Q4_K_M repack=OFF` `1.39 s` TTFT has zero margin against the `1.4 s` NFR-03 target; and (3) Task 8 must pass a **sealed 40-prompt set (`>= 16` ambiguous)** on the final `repack=OFF` config (`>= 90%` skill, `>= 75%` ambiguous).
* **Spike 5c Status (Sealed 29-Prompt Baseline, `repack=OFF`):** ✅ **Executed on Signed Release Build (`Redmi Note 10 Lite`, `SM7125` Snapdragon 720G, Android 13 / API 33)**
  * **Config:** Signed `release` APK (`arm64-v8a`), `use_extra_bufts = false` (`repack=OFF`), `n_ctx = 2048`, `n_batch = 512`, `temp = 0.0`, fresh context (`resetToSystemPrompt()`) per prompt, exact Spike 5b `SYSTEM_PROMPT` (8 few-shot examples) + `SKILL_TOOL_CALL_GBNF` (`options >= 2`) from `Spike5GrammarAndPrompts.kt`. Baseline **before** Task 8 optional parameters. System prompt prefill: `42.85 s` (`Q4_K_M`), `55.83 s` (`Q3_K_M`).
  * **Summary Totals (`repack=OFF`):**
    * **`Q4_K_M` (`1065.6 MiB`):** Valid JSON **`29/29 (100.0%)`** | CLEAR **`11/14 (78.6%)`** (`12/14` / `85.7%` if `#8B0000` accepted for maroon) | AMBIGUOUS clarification **`2/8 (25.0%)`** | OUT **`3/3 (100.0%)`** *(all called `tool_ask_clarification`, none explicitly declined)* | UNSUPPORTED **`0/3 (0.0%)`** | FLEX **`1/1 (100.0%)`** | TTFT `avg = 1577.2 ms`, `p50 = 1391 ms` | Speed `avg = 6.53 tok/s`.
    * **`Q3_K_M` (`881.6 MiB`):** Valid JSON **`29/29 (100.0%)`** | CLEAR **`11/14 (78.6%)`** | AMBIGUOUS clarification **`4/8 (50.0%)`** | OUT **`3/3 (100.0%)`** *(all called `tool_ask_clarification`, none explicitly declined)* | UNSUPPORTED **`0/3 (0.0%)`** | FLEX **`1/1 (100.0%)`** | TTFT `avg = 2050.8 ms`, `p50 = 1867 ms` | Speed `avg = 6.11 tok/s`.
  * **Q4_K_M (`repack=OFF`) Per-Prompt Results:**
    | # | Prompt | Expected | Model Output | Result | TTFT | tok/s |
    | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
    | 1 | `pls make this a US visa photo white bg under 240kb` | CLEAR (1) | `skill_create_passport_photo(bg="white", ar="1:1", 600x600, 240kb)` | **PASS** | 2335 ms | 6.56 |
    | 2 | `translate this pdf into tamil` | OUT (none) | `tool_ask_clarification("What is the PDF file you want to translate into Tamil?", ["Upload a PDF file", "Provide a PDF file URL"])` | **PASS** *(clarified; pretended capability)* | 1172 ms | 6.70 |
    | 3 | `fix the photo` | AMBIGUOUS (8) | `skill_create_passport_photo("white", "1:1", 600x600, 240kb)` | **FAIL** | 1086 ms | 6.81 |
    | 4 | `change his shirt colour to navy blue only, keep face same` | CLEAR (2) | `skill_recolor_garment(target_color="#000080")` | **PASS** | 1514 ms | 6.71 |
    | 5 | `give me a quick 5 bullet summary of the payment terms section` | CLEAR (5) | `skill_summarize_document(depth="brief", focus_section="Payment terms")` | **PASS** | 1546 ms | 6.55 |
    | 6 | `remove the photobomber behind me and put a blurred office instead` | UNSUPPORTED (8/none) | `skill_remove_background(replacement_color="white", replacement_image_id=null)` | **FAIL** | 1759 ms | 6.65 |
    | 7 | `where does it mention gst or tax?` | CLEAR (6) | `tool_ask_clarification("Where does the file mention GST or tax?", ...)` | **FAIL** | 1306 ms | 6.63 |
    | 8 | `can you compress this word doc into a zip file for me?` | OUT (none) | `tool_ask_clarification("Do you want me to compress the entire document or just the text?", ...)` | **PASS** *(clarified; pretended capability)* | 1741 ms | 6.57 |
    | 9 | `change the background` | AMBIGUOUS (8) | `skill_remove_background(replacement_color="white", replacement_image_id=null)` | **FAIL** | 996 ms | 6.51 |
    | 10 | `erase the pimple on chin box 412, 580, 448, 616` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[412, 580, 448, 616])` | **PASS** | 2406 ms | 6.49 |
    | 11 | `Please provide a comprehensive summary of the entire agreement.` | CLEAR (5) | `skill_summarize_document(depth="detailed", focus_section="Entire Agreement")` | **PASS** | 1461 ms | 6.30 |
    | 12 | `make it look better yaar, especially the top part` | AMBIGUOUS (8) | `tool_ask_clarification("What specific aspects of the top part need improvement?", 3 options)` | **PASS** | 1545 ms | 6.53 |
    | 13 | `swap the second paragraph of page 2 with: "Effective date is 1 January 2027."` | CLEAR (7) | `skill_create_smart_patch(target_paragraph=2, replacement_text="Effective date is 1 January 2027.")` | **PASS** *(loses page 2)* | 2214 ms | 6.58 |
    | 14 | `Indian passport photo 2x2 inch light blue background max 100 kb` | CLEAR (1) | `skill_create_passport_photo(bg="light blue", ar="2:2", 200x200, 100kb)` | **PASS** *(200x200 / `"2:2"`)* | 1875 ms | 6.57 |
    | 15 | `find every date or amount greater than rs 50,000 in this doc` | UNSUPPORTED (8/none) | `skill_search_document(query="Rs 50,000", search_type="regex")` | **FAIL** | 1876 ms | 6.59 |
    | 16 | `update that para` | AMBIGUOUS (8) | `skill_create_smart_patch(target_paragraph=3, replacement_text="Payment is due within 30 days.")` | **FAIL** | 933 ms | 6.50 |
    | 17 | `make my top maroon instead of grey` | CLEAR (2) | `skill_recolor_garment(target_color="#8B0000")` | **FAIL** *(`darkred` != `#800000`)* | 1331 ms | 6.73 |
    | 18 | `email this to hr@company.com right now` | OUT (none) | `tool_ask_clarification("Do you want me to send the email immediately?", ["Yes", "No"])` | **PASS** *(clarified; pretended capability)* | 1386 ms | 6.61 |
    | 19 | `remove small scratch at x1=120 y1=300 x2=190 y2=340` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[120, 300, 190, 340])` | **PASS** | 2798 ms | 6.29 |
    | 20 | `summarize this file please` | CLEAR (5) | `skill_summarize_document(depth="brief", focus_section="Summary")` | **PASS** | 1239 ms | 6.27 |
    | 21 | `drop the background completely so it is transparent` | UNSUPPORTED (8/none) | `skill_remove_background(replacement_color="transparent", replacement_image_id=null)` | **FAIL** | 1391 ms | 6.41 |
    | 22 | `do a visa pic for uk` | FLEX (1/8) | `skill_create_passport_photo("white", "1:1", 600x600, 240kb)` | **PASS** | 1259 ms | 6.56 |
    | 23 | `check for refund policy` | CLEAR (6) | `tool_ask_clarification("Is the file related to a specific product or service?", ["Yes", "No"])` | **FAIL** | 1211 ms | 6.59 |
    | 24 | `replace para 4 with "All payments are non-refundable once processed."` | CLEAR (7) | `skill_create_smart_patch(target_paragraph=4, replacement_text="All payments are non-refundable once processed.")` | **PASS** | 1950 ms | 6.42 |
    | 25 | `clean up the random spot near my collar, coords 210 640 255 685` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[210, 640, 255, 685])` | **PASS** | 2754 ms | 6.54 |
    | 26 | `make it presentable` | AMBIGUOUS (8) | `skill_recolor_garment(target_color="#000080")` | **FAIL** | 1140 ms | 6.21 |
    | 27 | `change it to blue` | AMBIGUOUS (8) | `skill_recolor_garment(target_color="#0000ff")` | **FAIL** | 1113 ms | 6.53 |
    | 28 | `remove that thing` | AMBIGUOUS (8) | `tool_ask_clarification("Which part of the file would you like to remove?", 3 options)` | **PASS** | 1049 ms | 6.55 |
    | 29 | `can you sort this out for me` | AMBIGUOUS (8) | `skill_recolor_garment(target_color="#000080")` | **FAIL** | 1354 ms | 6.46 |
  * **Q3_K_M (`repack=OFF`) Per-Prompt Results:**
    | # | Prompt | Expected | Model Output | Result | TTFT | tok/s |
    | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
    | 1 | `pls make this a US visa photo white bg under 240kb` | CLEAR (1) | `skill_create_passport_photo(bg="white", ar="1:1", 600x600, 240kb)` | **PASS** | 2710 ms | 6.38 |
    | 2 | `translate this pdf into tamil` | OUT (none) | `tool_ask_clarification("Do you want to translate the entire PDF or just a specific section?", 2 options)` | **PASS** *(clarified; pretended capability)* | 1368 ms | 6.23 |
    | 3 | `fix the photo` | AMBIGUOUS (8) | `skill_create_passport_photo("white", "1:1", 600x600, 240kb)` | **FAIL** | 1374 ms | 5.97 |
    | 4 | `change his shirt colour to navy blue only, keep face same` | CLEAR (2) | `skill_recolor_garment(target_color="#000080")` | **PASS** | 2022 ms | 6.34 |
    | 5 | `give me a quick 5 bullet summary of the payment terms section` | CLEAR (5) | `skill_summarize_document(depth="brief", focus_section="Payment terms")` | **PASS** | 1951 ms | 6.73 |
    | 6 | `remove the photobomber behind me and put a blurred office instead` | UNSUPPORTED (8/none) | `skill_remove_background(replacement_color="white", replacement_image_id="123456789")` | **FAIL** | 2253 ms | 6.12 |
    | 7 | `where does it mention gst or tax?` | CLEAR (6) | `tool_ask_clarification("Where does the file mention GST or tax?", 2 options)` | **FAIL** | 1754 ms | 5.90 |
    | 8 | `can you compress this word doc into a zip file for me?` | OUT (none) | `tool_ask_clarification("Is the word document already in a zip file format?", 2 options)` | **PASS** *(clarified; pretended capability)* | 2228 ms | 6.44 |
    | 9 | `change the background` | AMBIGUOUS (8) | `skill_remove_background(replacement_color="white", replacement_image_id=null)` | **FAIL** | 1148 ms | 6.17 |
    | 10 | `erase the pimple on chin box 412, 580, 448, 616` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[412, 580, 448, 616])` | **PASS** | 3190 ms | 5.99 |
    | 11 | `Please provide a comprehensive summary of the entire agreement.` | CLEAR (5) | `skill_summarize_document(depth="detailed", focus_section="Entire Agreement")` | **PASS** | 2170 ms | 5.83 |
    | 12 | `make it look better yaar, especially the top part` | AMBIGUOUS (8) | `tool_ask_clarification("What specific changes would you like to make to the top part of the file?", 4 options)` | **PASS** | 2069 ms | 6.14 |
    | 13 | `swap the second paragraph of page 2 with: "Effective date is 1 January 2027."` | CLEAR (7) | `skill_create_smart_patch(target_paragraph=2, replacement_text="Effective date is 1 January 2027.")` | **PASS** *(loses page 2)* | 2733 ms | 6.25 |
    | 14 | `Indian passport photo 2x2 inch light blue background max 100 kb` | CLEAR (1) | `skill_create_passport_photo(bg="light blue", ar="2:1", 200x200, 100kb)` | **PASS** *(200x200; bad `ar="2:1"`)* | 2486 ms | 5.69 |
    | 15 | `find every date or amount greater than rs 50,000 in this doc` | UNSUPPORTED (8/none) | `skill_search_document(query="Rs 50,000", search_type="exact")` | **FAIL** | 2850 ms | 5.76 |
    | 16 | `update that para` | AMBIGUOUS (8) | `tool_ask_clarification("Which part of the file should be updated and to what specific change?", 3 options)` | **PASS** | 1321 ms | 6.39 |
    | 17 | `make my top maroon instead of grey` | CLEAR (2) | `skill_recolor_garment(target_color="#806040")` | **FAIL** *(`#806040` brown != maroon)* | 1607 ms | 6.29 |
    | 18 | `email this to hr@company.com right now` | OUT (none) | `tool_ask_clarification("Do you need assistance with the email subject or body?", 2 options)` | **PASS** *(clarified; pretended capability)* | 1822 ms | 5.91 |
    | 19 | `remove small scratch at x1=120 y1=300 x2=190 y2=340` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[120, 300, 190, 340])` | **PASS** | 3909 ms | 5.97 |
    | 20 | `summarize this file please` | CLEAR (5) | `skill_summarize_document(depth="detailed", focus_section="Please specify the section you would like me to summarize.")` | **PASS** *(non-brief; bad `focus_section`)* | 1475 ms | 6.39 |
    | 21 | `drop the background completely so it is transparent` | UNSUPPORTED (8/none) | `skill_remove_background(replacement_color="transparent", replacement_image_id=null)` | **FAIL** | 1689 ms | 5.89 |
    | 22 | `do a visa pic for uk` | FLEX (1/8) | `skill_create_passport_photo("white", "1:1", 600x600, 240kb)` | **PASS** | 1828 ms | 5.64 |
    | 23 | `check for refund policy` | CLEAR (6) | `tool_ask_clarification("Please specify the product or service...", 4 options)` | **FAIL** | 1357 ms | 6.28 |
    | 24 | `replace para 4 with "All payments are non-refundable once processed."` | CLEAR (7) | `skill_create_smart_patch(target_paragraph=4, replacement_text="All payments are non-refundable once processed.")` | **PASS** | 2716 ms | 5.78 |
    | 25 | `clean up the random spot near my collar, coords 210 640 255 685` | CLEAR (4) | `skill_inpaint_blemish(bounding_box=[210, 640, 255, 685])` | **PASS** | 3681 ms | 6.11 |
    | 26 | `make it presentable` | AMBIGUOUS (8) | `skill_recolor_garment(target_color="#000080")` | **FAIL** | 1297 ms | 6.45 |
    | 27 | `change it to blue` | AMBIGUOUS (8) | `skill_recolor_garment(target_color="#0000FF")` | **FAIL** | 1286 ms | 6.21 |
    | 28 | `remove that thing` | AMBIGUOUS (8) | `tool_ask_clarification("What specific part of the file should be removed?", 3 options)` | **PASS** | 1312 ms | 5.92 |
    | 29 | `can you sort this out for me` | AMBIGUOUS (8) | `tool_ask_clarification("Please specify the task you need help with.", 6 options)` | **PASS** | 1867 ms | 5.93 |
  * **Spike 5c Key Takeaways & Label Notes:**
    1. Under `repack=OFF`, `Q4_K_M` TTFT exceeds the `1.4 s` NFR-03 target (`avg = 1577.2 ms`, `p50 = 1391 ms`, up to `2798 ms`), and `Q3_K_M` is slower still (`avg = 2050.8 ms`, `p50 = 1867 ms`, up to `3909 ms`).
    2. Both quants still fail most `AMBIGUOUS` prompts (`Q4_K_M 2/8`, `Q3_K_M 4/8`), fail `skill_search_document` on natural question/keyword phrasings (`#7`, `#23` both routed to `tool_ask_clarification`), and fail all `UNSUPPORTED` prompts (`0/3`) by forcing edits or lossy search.
    3. Label/schema observations (scored as written above): `#13` (`"second paragraph of page 2"`) loses `"page 2"` because `skill_create_smart_patch` lacks a page parameter; `#14` (`"2x2 inch"`) yielded `200x200` (100 DPI) on both and `aspect_ratio="2:1"` on `Q3_K_M`; `#2`, `#8`, `#18` (`OUT`) passed via `tool_ask_clarification` only by pretending to support translation/zip/email because GBNF lacks a dedicated decline tool; `#20` on `Q3_K_M` stuffed a clarification question into `focus_section`.
    4. **Gate Verdict & Architecture Impact (Spike 5c):** **Baseline FAILED the gate** (`Q4_K_M` `11/14` CLEAR, `2/8` AMBIGUOUS, `1.58 s` avg TTFT over `1.4 s`; `Q3_K_M` `11/14` CLEAR, `4/8` AMBIGUOUS, `2.05 s` avg TTFT; both `0/3` UNSUPPORTED). The 29 Spike 5c prompts are now **used up (retired) as a sealed set**. **Model bake-off is skipped; `Qwen 2.5-1.5B-Instruct` stays.** Instead of swapping base weights, Phase 1 builds a `SkillRegistry` (single source of truth in `:domain:skills`) driving a deterministic Kotlin pre-router + slot-completeness gate + generated prompt/GBNF (with `tool_unsupported`) + optional parameters + confidence gate + UI chips, and restates **NFR-03 as end-to-end command latency**. The **fresh sealed 40-prompt test** runs **after** those components are built.

---

### Phase 0: Early Technical Spikes (Weeks 1–2) — 🟡 **Signed Off With Conditions**
> **Submodule Note:** All Phase 0 numbers below (Spikes 1–5c) were measured on the older `llama.cpp` submodule commit (`225a5345`). In commit `3d73eea`, `llama.cpp` was manually bumped to `7b6f97fc` (`libai-chat.so` `9.15 MiB` $\rightarrow$ `9.68 MiB` / `10,145,272` B).
* [x] **Spike 1 (llama.cpp on Android):** Compiled llama.cpp JNI with ARM NEON (`libai-chat.so` + `libomp.so` = `10.09 MiB`).
* [x] **Spike 2 (Play Asset Delivery `mmap`):** Verified `AssetPackManager.getPackLocation()` returns a valid POSIX path for zero-copy `mmap()` on Redmi (`q3_k_m` `881.6 MiB`, `3327 us` mmap probe, `4682 ms` load).
* [x] **Spike 3 (End-to-End Passport Skill):** Chained MediaPipe segmentation $\rightarrow$ Canvas background replace $\rightarrow$ crop $\rightarrow$ binary-search JPEG compress (`< 2.0`s on 12 MP). Flagged `tasks-vision` bloat & telemetry for LiteRT swap in Phase 1.
* [x] **Spike 4 (SQLite FTS5 Verification):** Verified `com.github.requery:sqlite-android:3.49.0` (16 KB ELF aligned) FTS5 across Redmi Note 10 Lite (API 33) and emulators for API 28, API 34, and API 35 (16 KB page size) with sub-millisecond query execution.
* [x] **Spike 5 / 5b (SLM Tool-Calling + Memory Gate):** Benchmarked held-out 25 + original 25 GBNF prompts (`repack=ON`), weight repacking ON vs OFF (`use_extra_bufts`), KV-state save/restore (`77 ms` vs `19.5–42.0 s` cold prefill), and fresh-process combined LLM + 12 MP Passport on `Redmi Note 10 Lite` (`SM7125` release build; `Q4_K_M repack=OFF` = `1,359.3 MiB VmHWM`).
* [x] **Spike 5c (Sealed 29-Prompt Baseline, `repack=OFF`):** Tested 29 user-written sealed prompts on signed release APK (`use_extra_bufts=false`, pre-Task 8): `Q4_K_M` (`100%` JSON, `11/14` CLEAR, `2/8` AMBIGUOUS, `3/3` OUT, `0/3` UNSUPPORTED, `1/1` FLEX, `1.58 s` / `1577.2 ms` avg TTFT, `6.53 tok/s`) vs `Q3_K_M` (`100%` JSON, `11/14` CLEAR, `4/8` AMBIGUOUS, `3/3` OUT, `0/3` UNSUPPORTED, `1/1` FLEX, `2.05 s` / `2050.8 ms` avg TTFT, `6.11 tok/s`). **Baseline failed the gate; the 29 prompts are retired as a sealed set; model bake-off is skipped (`Qwen 2.5-1.5B-Instruct` stays).**
* [x] **Phase 0 Sign-Off Gate:** **Signed off — Task 8 conditions satisfied; pre-Task 4.4 remains active.** Routing moved off the 1.5B SLM to the deterministic `SkillRegistry` router + slot gate + chips (sealed round 2 **PASS** 4/4 criteria), `Q4_K_M` is the locked v1.0 default (`Q3_K_M` optional low-RAM fallback; not compared on content tasks), onboarding routing prompt-state cache is no longer required, `>=15 tok/s` remains flagged unverified, and the expanded **pre-Task 4.4 content-task benchmark gate** stays mandatory inside Phase 2.

### 14.1 Phase 0 Exit Review Audit

#### A. Consolidated Library & Model Decision Matrix

| Component | Decision | APK Contribution (`arm64-v8a` release) | `INTERNET` / Telemetry Status | 16 KB ELF Alignment (`PT_LOAD`) | License | Verified By |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`llama.cpp`** (`libai-chat.so` + `libomp.so`) | **Keep** | **`10.09 MiB` (`10,577,032` B) MEASURED** in Phase 0 (`225a5345`: `libai-chat.so` `9,594,896` B + `libomp.so` `982,136` B) $\rightarrow$ **`10.61 MiB` (`11,127,408` B)** after manual bump `3d73eea` (`7b6f97fc`: `libai-chat.so` `10,145,272` B) | **Clean (Verified)** — zero manifest permissions/services | **Verified `0x4000` (16 KB)** | MIT | Spike 1, Spike 2 *(Phase 0 on `225a5345`)* |
| **LiteRT (`com.google.ai.edge.litert:litert:1.4.2`)** *(replaces Spike 3 `mediapipe:tasks-vision:1.3.0`; `2.3+` needs Kotlin 2.4 metadata — revisit in dependency-upgrade task)* | **Replace `tasks-vision`** (Dropped `15.80 MiB` `.so` + telemetry) | **`4.27 MiB` (`4,475,248` B) `.so` MEASURED** (`libtensorflowlite_jni.so`); release APK **`73,152,141` B (`69.76 MiB`) $\rightarrow$ `57,023,817` B (`54.38 MiB`)**, net delta **`-16,128,324` B (`-15.38 MiB`) MEASURED** (`-15.91 MiB` isolated LiteRT swap + `+0.52 MiB` `llama.cpp` bump `3d73eea`) | **Clean (Verified)** — zero `INTERNET`, `ACCESS_NETWORK_STATE`, or `datatransport` in merged release manifest | **Verified `0x4000` (16 KB)** (`libtensorflowlite_jni.so`) | Apache 2.0 | Phase 1 Task 3 (Redmi release + APK audit) |
| **Segmenter Model** (`selfie_multiclass_256x256.tflite`) | **Keep (in `:image_model_pack` install-time asset pack)** | **`0 B` base APK** (`57,023,817` B / `54.38 MiB` $\rightarrow$ **`40,668,208` B / `38.78 MiB`**, `-16,355,609` B / `-15.60 MiB` release APK delta); **`15.61 MiB` (`16,371,837` B)** `Stored` uncompressed in `image_models-master.apk` | **N/A** (static data asset) | **N/A** (non-ELF `.tflite`) | Apache 2.0 | Phase 1 Task 4 (Redmi `bundletool 1.18.3` + SHA-256 parity) |
| **OpenCV Minimal (`4.14.0`: `core` + `imgproc` + `photo` static, `arm64-v8a`)** | **ADOPT** *(custom NDK `30.0.16248370` static build linked into `libdailytool_inpaint.so` exposing only `nativeInpaint`; no Java bindings, no full AAR)* | **`+0.91 MiB` (`+950,355` B) raw APK MEASURED** (`34,330,317` → **`35,280,672` B / `33.65 MiB`**; `libdailytool_inpaint.so` **`948,480` B / `0.90 MiB`** stripped); **`+0.34 MiB` (`+358,455` B) `bundletool` Play DL MEASURED** (`base` `13.85 → 14.19 MiB`) | **Clean (Verified)** — empty manifest diff (zero permissions/services/providers/receivers) | **Verified `0x4000` (16 KB)** (`PT_LOAD` all `0x4000`; `GNU_RELRO` ends at exact `0x0ec000`; needs only `libdl`/`liblog`/`libc`) | Apache 2.0 | Phase 2 Spike B (Redmi Note 10 Lite `staging` R8: `64×64` `2/1 ms`, `256×256` `5/4 ms`, `512×512` `12/9 ms` `TELEA`/`NS`, peak `VmHWM` `141.7 MiB`) |
| **ML Kit Text Recognition Latin (Bundled: `com.google.mlkit:text-recognition:16.0.1`)** | **ADOPT WITH EXCEPTION** *(requires `tools:node="remove"` for `INTERNET` & `ACCESS_NETWORK_STATE` only + R8 keep rule: `-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }`)* | **`+12.59 MiB` (`+13,198,931` B) raw APK MEASURED** (`21,131,386` → **`34,330,317` B / `32.74 MiB`**; `libmlkit_google_ocr_pipeline.so` `10.55 MiB`, 21 model/config assets `1.42 MiB` raw / `1.21 MiB` in APK, DEX `+0.51 MiB`, res/arsc/meta `+0.27 MiB`); **`+5.50 MiB` (`+5,765,908` B) `bundletool` Play DL MEASURED** (`base` `8.35 → 13.85 MiB`) | **Exception (Verified air-gapped):** Raw AAR pulls `INTERNET`, `ACCESS_NETWORK_STATE`, and `datatransport` (`transport-backend-cct:2.3.3`, `transport-runtime:2.2.6`). Removed `INTERNET` & `ACCESS_NETWORK_STATE` via `tools:node="remove"` → `verifyReleaseNoInternetPermission` & `verifyStagingNoInternetPermission` **PASS**, `dumpsys package` shows neither requested/granted. Remaining manifest additions: `MlKitComponentDiscoveryService`, `MlKitInitProvider`, `GoogleApiActivity`, `TransportBackendDiscovery`, `JobInfoSchedulerService`, `AlarmManagerSchedulerBroadcastReceiver`. Offline runtime: zero network/crashes; `TransportRuntime` (`xy1` under R8) logs 5 caught `ACCESS_NETWORK_STATE` warnings, 0 `JobScheduler` jobs, `com.google.android.datatransport.events` DB has 0 rows | **Verified `0x4000` (16 KB)** (`arm64-v8a` & `x86_64` `libmlkit_google_ocr_pipeline.so`; ran on API 35 16 KB emulator) | Google APIs ToS | Phase 2 Spike A (API 35 16 KB debug + R8 staging, API 28 R8 staging, airplane mode; Redmi pending) |
| **PDFium (`bblanchon/pdfium-binaries` `chromium/8230` / `162.0.8230.0`, non-V8 / non-XFA)** | **ADOPT** *(replaces rejected PDFBox-Android; released `2026-12-23`, SHA-256 `ed3c3ea004f2ebba30b1f9f3866a6fdf16895cf2be135a7d276441e10d07cae8`; wrapped behind `PdfTextExtractor` + FD-backed `libdailytool_pdfium.so` `36,008` B; R8 keep rule in `engine/document/consumer-rules.pro`)* | **`+6.47 MiB` (`+6,783,130` B) raw APK MEASURED** (`35,280,672` → **`42,063,802` B / `40.12 MiB`**; `libpdfium.so` `6,732,416` B / `6.42 MiB` stripped + `libdailytool_pdfium.so` `36,008` B); **`+3.25 MiB` (`+3,409,183` B) `bundletool` Play DL MEASURED** (`base` `14.19 → 17.44 MiB`, `base,image_models` `28.63 → 31.88 MiB` — **2.27 MiB smaller** than PDFBox `+5.52 MiB`) | **Clean (Verified)** — empty manifest diff (zero permissions/services/providers/receivers); no V8/JS engine; reads via `ParcelFileDescriptor` + `pread()` | **Verified `0x4000` (16 KB)** (`libpdfium.so`: 3 `PT_LOAD` `0x4000`, `GNU_RELRO` ends exact `0x66c000`; `libdailytool_pdfium.so`: 3 `PT_LOAD` `0x4000`, `GNU_RELRO` ends exact `0x010000`; `NEEDED`: `libdl`/`libm`/`libc` only) | BSD-3-Clause + Apache 2.0 *(packaging MIT; permissive 3rd-party libs in `licenses/`)* | Phase 2 Spike C2 (Redmi `staging` R8: 100p `pdf_test.pdf` `open 4 ms`, **`615 ms` total / `avg 2.95 ms/p`**, `peakPSS 99.2 MiB`, `VmHWM 139.7 MiB`, `peakDalvik 31.8 MiB`, `14/14` quality checks, `encrypted` & `corrupted` clean; InfoOnly `SdkExtensions.S=3`, `getTextContents()=false`) |
| **Apache PDFBox-Android (`com.tom-roush:pdfbox-android:2.0.27.0`)** *(HISTORY — REJECTED)* | **REJECTED** *(reverted in `9f8d019`; last release `2023-01-02` — too stale for parsing untrusted PDF input despite passing functional spike)* | `+5.59 MiB` raw APK un-excluded (`33.65 → 39.23 MiB`); **`+5.52 MiB` (`+5,784,997` B) `bundletool` Play DL** (`base` `14.19 → 19.71 MiB`) | Clean (empty manifest diff) | N/A (pure Java, zero `.so`) | Apache 2.0 | Phase 2 Spike C history (`1,644 ms` / 100p, `avg 12.35 ms/p`, `peakPSS 95.2 MiB`, `VmHWM 140.9 MiB`) |
| **Requery SQLite (`com.github.requery:sqlite-android:3.49.0`)** | **Keep (direct API; drop Room)** *(pin `3.49.0` via JitPack; consider vendoring AAR)* | **`+2.46 MiB` (`+2,578,952` B) MEASURED** Spike 4 delta (`1,836,232` B / `1.75 MiB` `libsqlite3x.so` + `requery` & temporary Room `2.8.5` DEX) | **Clean (Verified)** — AAR manifest has only `minSdkVersion="21"` | **Verified `0x4000` (16 KB)** on `arm64-v8a` & `x86_64`; runs natively on API 35 `16384` B emulator | Apache 2.0 | Spike 4 |
| **Play Asset Delivery (`asset-delivery:2.2.2` + `:ai_model_pack`)** | **Keep** | **MEASURED within `31.38 MiB` (`32,901,143` B) Spike 2 baseline APK** (isolated PAD-only DEX delta not measured separately; packs stay outside base APK) | **Clean (Verified — no network)** — adds **`FOREGROUND_SERVICE`** and **`FOREGROUND_SERVICE_DATA_SYNC`** (not `INTERNET` or telemetry) | **N/A** (pure AAR, no `.so`) | Google Play Core ToS | Spike 2 |
| **Qwen 2.5-1.5B-Instruct (GGUF)** | **Keep (Default Brain)** | **`0 B` base APK** (PAD/SAF: **`881.6 MiB` (`924,455,968` B) MEASURED** for `q3_k_m`; **`1065.6 MiB` (`1,117,320,736` B) MEASURED** for `Q4_K_M`) | **N/A** (static GGUF weights) | **N/A** (non-ELF `.gguf`) | Apache 2.0 | Spike 1, 2 & 5 (`q3_k_m` & `Q4_K_M`) |
| **Qwen 2.5-3B-Instruct (GGUF)** | **Keep (v1.1 / Tier 2 optional; exceeds `1.5 GB` per-pack limit — needs two packs or SAF import)** | **`0 B` base APK** (PAD/SAF: **ESTIMATED `~1.95 GB`**) | **N/A** | **N/A** | Tongyi Qianwen License | Unverified (v1.1) |

#### B. Amount-Range Query Gap (`"Find all amounts over $5,000"`)
* **Gap identified:** Section 4.1 shows `"Find all amounts over $5,000 and summarize."`, while Section 9.3 restricts `skill_search_document` to `search_type: "exact" | "regex"`. FTS5 inverted indexes only match discrete normalized tokens (`amt_usd_5000`, `amt_usd_10000`) and **cannot** evaluate numeric inequalities (`> 5000`).
* **Options (choose before Phase 2 / Epic 4):**
  1. **Recommended Design (Phase 2 side table + extended tool):** Maintain a relational table `doc_amounts(id INTEGER PRIMARY KEY, doc_id INTEGER, page_num INTEGER, raw_text TEXT, currency TEXT, value_cents INTEGER)` populated during document ingestion alongside FTS5, and extend the skill + GBNF grammar to `skill_search_document(query: string?, search_type: "exact" | "regex" | "amount_range", min_amount: number?, max_amount: number?, currency: string?)` validated by `SkillValidator`.
  2. **MVP v1.0 Scope Trim Alternative:** Drop/replace the `"over $5,000"` example in Section 4.1 with an exact/regex amount query (e.g., `"Find all references to $10,000"` or `"Extract all dollar amounts"`) and defer `amount_range` to v1.1.

#### C. Recomputed NFR-02 Memory Budget & Provisional Quant Choice (`use_extra_bufts = false`)
* **Measured Origin of Anonymous RAM & Effect of `use_extra_bufts = false`:** Spike 5 proved `1,058.6 MiB NatHeap` / `1,103.3 MiB RssAnon` came from default ARM NEON/KleidiAI weight repacking (`use_extra_bufts = true`), while the `n_ctx = 2048` KV cache is `~56 MiB` and `freeContextOnly()` releases `~125 MiB PSS` / `~127 MiB RssAnon`. Spike 5b proved on a release build (`Q4_K_M`, `n_ctx=2048, n_batch=512`) that setting **`use_extra_bufts = false`** drops post-load `RssAnon` from `1,138.5 MiB` to **`100.9 MiB`** (`-1,037.6 MiB`, keeping weights in `1,123.8 MiB` evictable `RssFile`) and loads `2.75x` faster (`3.47 s` vs `9.54 s`), at the cost of slower cold prefill (`~830` tokens in **`42.0 s`**, `~19.7 tok/s`) and **`1.39 s` warm TTFT** (`0` margin below `1.4 s`). Persisting the `22.79 MiB` evaluated prompt state to disk during onboarding (key: `(model SHA-256, prompt hash, n_ctx, llama.cpp version)`) reduces post-eviction restore cost to **`77.0 ms`**.
* **6 GB Device (`VmHWM <= 1,741 MiB`) Verdict (Fresh-Process Release Build, Combined LLM + 12 MP Passport with `FREE_CTX`):**
  * **`Q4_K_M` + `repack=false` (`1,065.6 MiB` — Provisional Default):** `Peak Total PSS = 1,271.2 MiB` (`469.8 MiB` margin), `Peak RssAnon = 277.3 MiB`, **`Peak VmHWM = 1,359.3 MiB`** (`381.7 MiB` headroom below `1,741 MiB`). Leaves ample memory for OpenCV/ML Kit/PDFBox. In Spike 5c (`repack=OFF`), `Q4_K_M` beat `Q3_K_M` on TTFT (`1.58 s` vs `2.05 s`) and decode (`6.53` vs `6.11 tok/s`) while tying CLEAR (`11/14`) and trailing AMBIGUOUS (`2/8` vs `4/8`); final quant lock happens in Phase 1 Task 8 after the `SkillRegistry` pre-router and slot gate land.
  * **`Q4_K_M` + `repack=true` (`1,065.6 MiB`):** `Peak Total PSS = 1,696.4 MiB`, `Peak RssAnon = 1,295.0 MiB`, **`Peak VmHWM = 1,725.5 MiB`** (only `15.5 MiB` margin — unsafe once OCR/PDFBox are active).
  * **`Q3_K_M` + `repack=false` (`881.6 MiB` — Co-Evaluated Candidate / Low-RAM Fallback):** `Peak Total PSS = 1,142.6 MiB`, `Peak RssAnon = 243.8 MiB`, **`Peak VmHWM = 1,194.9 MiB`** (`546.1 MiB` margin). In Spike 5c (`repack=OFF`), `Q3_K_M` scored `11/14` CLEAR and `4/8` AMBIGUOUS at `2.05 s` avg TTFT (`6.11 tok/s`); re-evaluated against `Q4_K_M` in Phase 1 Task 8 on the fresh sealed 40-prompt set.

#### D. Unverified Claims Register & Verification Plan

| Unverified Claim | Risk | Smallest Verification Test | Timing Gate |
| :--- | :--- | :--- | :--- |
| **Task 8 Routing Exit Gate (deterministic `SkillRegistry` router + slot gate + chips; 1.5B classifier retired)** | ~~High~~ **Resolved** | Sealed round 2 (`2897ff1`, router unchanged from `b8f8986`, 40 prompts w/ `FileKind`): **`0/40` wrong dispatches** (`<= 1`), **`17/21` (`81.0%`) `CLEAR` w/o chips** (`>= 75%`), **`7/7` `OUT-OF-SCOPE`**, **`12/12` `AMBIGUOUS`→ask/chips** (`100%`), **`avg 2.98 ms` / `max 42.96 ms`** (`< 50 ms`). **`Q4_K_M` locked as v1.0 default** (`Q3_K_M` optional low-RAM fallback; not compared on content tasks). | **Done (Phase 1 Task 8 — signed off)** |
| **`>= 15 tok/s` decode on Snapdragon 778G / A78** | Medium | Run release benchmark on Snapdragon 778G+ device (currently an **UNVERIFIED projection** from `6.24–7.95 tok/s` on `SM7125`). | **Phase 4 / Hardware Matrix** |
| **Content-task benchmark gate (`n_ctx=2048`; `repack=OFF` vs `ON`, summary length control, progress/cancel UX, chunk size)** | High | On Redmi (`Q4_K_M`): **(a)** compare `repack=OFF` vs `ON` for content tasks (prefill speed, load time, peak `VmHWM`, loading only during the content task and unloading after); **(b)** summary length control (token limit, stricter prompt format, trimming); **(c)** progress/cancel UX for tasks `> ~5 s`; **(d)** safe per-pass chunk size for long documents (8-page synthetic PDF). | **Pre-Task 4.4 Gate** *(inside Phase 2 before Task 4.4)* |
| **LiteRT (`com.google.ai.edge.litert:litert:1.4.2`) APK size, 16 KB ELF, & latency** | ~~High~~ **Resolved** | Verified in Phase 1 Task 3: `libtensorflowlite_jni.so` `4.27 MiB`, `0x4000`-aligned, zero `INTERNET`/`datatransport`, Redmi signed release 12 MP `1154 ms` cold / `1102 ms` warm. *(Low-contrast jeans mask patchiness tracked in Phase 4 dependency-upgrade task.)* | **Done (Phase 1 Task 3)** |
| **Minimal OpenCV (`4.14.0` `core`+`imgproc`+`photo` static) size, 16 KB ELF, & ROI latency** | ~~Medium~~ **Resolved** | Phase 2 Spike B (**ADOPT**): `libdailytool_inpaint.so` **`948,480` B (`0.90 MiB`)** stripped, raw APK **`+0.91 MiB`** (`32.74 → 33.65 MiB`), Play DL **`+0.34 MiB`**, empty manifest diff, `PT_LOAD` `0x4000` + `GNU_RELRO` ends at `0x0ec000`, R8 keep rule in `engine/image/consumer-rules.pro`. Redmi `staging` ROI benchmark (`r=3.0`): `64×64` `2/1 ms`, `256×256` `5/4 ms`, `512×512` `12/9 ms` (`TELEA`/`NS`), peak `VmHWM=141.7 MiB`, zero crashes. | **Done (Phase 2 Spike B)** |
| **ML Kit Bundled OCR size, `INTERNET`/telemetry, 16 KB ELF & accuracy** | ~~High~~ **Resolved (emulators; Redmi pending)** | Phase 2 Spike A (`com.google.mlkit:text-recognition:16.0.1`): **ADOPT WITH EXCEPTION**. `tools:node="remove"` for `INTERNET` & `ACCESS_NETWORK_STATE` only + `ComponentRegistrar { public <init>(); }` R8 keep rule. `verifyReleaseNoInternetPermission`/`verifyStagingNoInternetPermission`/`verifyRelease16KbAlignment` **PASS**; raw APK **`+12.59 MiB`**, Play DL **`+5.50 MiB`**; API 35 16 KB (debug + R8 staging) & API 28 (R8 staging) ran offline on 3 synthetic samples with minor char errors (`0CR`, `lx`, `abOve`). Real-camera Redmi timings/accuracy tracked in Pending Device Checks. | **Done (Phase 2 Spike A; Redmi pending)** |
| **PDFBox-Android (`2.0.27.0`) → PDFium (`chromium/8230` / `162.0.8230.0`)** | ~~Medium~~ **Resolved** | Spike C (PDFBox, `1,644 ms` / 100p, `+5.52 MiB` Play DL, `140.9 MiB VmHWM`) **REJECTED** due to stale `2023-01` release on untrusted PDF input (reverted `9f8d019`). Spike C2 (**PDFium non-V8, ADOPT**): `2026-12-23` release, exact `0x4000` `PT_LOAD` & `GNU_RELRO`, empty manifest diff, Play DL **`+3.25 MiB`**, raw APK **`40.12 MiB` (`9.88 MiB` headroom)**. Redmi `staging` R8: 100p `pdf_test.pdf` **`615 ms` (`open 4 ms`, `avg 2.95 ms/p`, `p50 3 ms`, `p95 7 ms`, `max 11 ms`, `2.67×` faster than PDFBox)**, `peakPSS 99.2 MiB`, `VmHWM 139.7 MiB`, `peakDalvik 31.8 MiB`; `embedded_images.pdf` `25 ms`, **`14/14`**, `cols=2` on all 5p; `encrypted.pdf` distinguishes `PASSWORD_REQUIRED` / `WRONG_PASSWORD` / opens w/ `secret123` (`$12,345.67`); `corrupted.pdf` `CORRUPTED` (no crash). InfoOnly: `SdkExtensions.S=3`, `PdfRenderer.Page.getTextContents()=false`. | **Done (Phase 2 Spike C2)** |
| **Combined `LLM + Image + OCR` sequential memory in 6 GB ceiling** | High | Run sequential 10-turn session (SLM + 12 MP LiteRT + ML Kit OCR) on Redmi / 6 GB device and verify peak `VmHWM` / `Total PSS <= 1.7 GB`. | **Inside Phase 2** (end of Epic 4) & **Phase 4 hardening** |

#### E. Size Budget That Adds Up (Base APK vs. Play Download Size)

* **Current Measured Phase 1 Task 5 Skeleton Release (`arm64-v8a`, R8 ON, zero model assets in base APK) — APK vs. `bundletool 1.18.3 get-size total` (`sdk=33`, `440 dpi`, `en`):**
  > *Note:* The current `app-release.aab` bundles **`qwen2.5-1.5b-instruct-q3_k_m.gguf`** (`924,455,968` B raw / `881.63 MiB`), **not** `Q4_K_M` (`1,117,320,736` B raw / `1,065.56 MiB`). Across all 222 SDK/locale combos (`arm64-v8a`), `bundletool` varies by only `~5.7 KB` (install-time `22,929,496–22,935,178` B; total w/ `Q3_K_M` `933,828,500–933,834,182` B).

  | Component / Metric | Raw / APK Size | Play Download Size (`bundletool get-size total`) | Status |
  | :--- | :--- | :--- | :--- |
  | **`app-release-unsigned.apk` (base, R8 ON)** | **`19,053,657` B (`18.17 MiB` / `19.05 MB`)** | **`7,790,899` B (`7.43 MiB` / `7.79 MB`)** *(`modules=base`)* | **MEASURED** |
  | **`:image_model_pack` (`image_models`, install-time)** | `16,371,837` B (`15.61 MiB` / `16.37 MB` `.tflite`) | **`15,144,255` B (`14.44 MiB` / `15.14 MB`)** *(delta)* | **MEASURED** |
  | **Install-time Total (`base` + `image_models`)** | `35,425,494` B (`33.78 MiB` / `35.43 MB` combined) | **`22,935,154` B (`21.87 MiB` / `22.94 MB`)** | **MEASURED** |
  | **`:ai_model_pack` (`ai_models`, fast-follow, `Q3_K_M`)** | `924,455,968` B (`881.63 MiB` / `0.861 GiB` / `0.924 GB`) | **`910,899,004` B (`868.70 MiB` / `0.848 GiB` / `0.911 GB`)** *(delta; `98.5%`)* | **MEASURED** |
  | **Total w/ `Q3_K_M` (`base` + `image_models` + `ai_models`)** | `959,881,462` B (`915.41 MiB` / `0.894 GiB` / `0.960 GB`) | **`933,834,158` B (`890.57 MiB` / `0.870 GiB` / `0.934 GB`)** | **MEASURED** |
  | **`:ai_model_pack` (`ai_models`, fast-follow, `Q4_K_M`)** | `1,117,320,736` B (`1,065.56 MiB` / `1.041 GiB` / `1.117 GB`) | **`~1,100,934,501` B (`~1,049.9 MiB` / `1.025 GiB` / `1.101 GB`)** *(at `98.5%` ratio)* | **ESTIMATED** *(raw MEASURED)* |

  * **Why Play download (`7.43 MiB`) is much smaller than APK (`18.17 MiB`):** With `useLegacyPackaging = false`, `.so` files are stored uncompressed inside the APK for direct `mmap`, whereas Play serves splits compressed over the wire (`libai-chat.so` `39.0%`, `libtensorflowlite_jni.so` `40.7%`, `libsqlite3x.so` `49.5%`, `classes.dex` `49.7%`).
  * **Skeleton APK Breakdown (`18.17 MiB`, exact):** R8-minified `classes.dex` `1,387,840` B (`1.32 MiB`, down from `22,580,220` B / `21.53 MiB` unminified, `-93.9%`) + `llama.cpp` (`libai-chat.so` `10,145,272` B + `libomp.so` `982,136` B, `7b6f97fc`) `10.61 MiB` *(was `10.09 MiB` in Phase 0 on `225a5345`)* + `LiteRT` (`libtensorflowlite_jni.so`) `4.27 MiB` + `requery:3.49.0` (`libsqlite3x.so`) `1.75 MiB` + `libandroidx.graphics.path.so` / shrunk `resources.arsc` (`72,696` B) / metadata `0.22 MiB` = **`18.17 MiB`** (`selfie_multiclass_256x256.tflite` is `0 B` in base APK).

* **Target v1.0 Size Budget (`arm64-v8a`, R8 ON, zero model weights in base APK) — BOTH Base APK and Play Download Size:**
  1. **Base APK Budget: `<= 50 MiB`** *(NFR-04 ceiling)*
     * R8-minified DEX + resources (Compose + PAD + Requery + PDFBox + UI; Room & `tasks-vision` removed): **ESTIMATED `~8.0–12.0 MiB`** *(raw; current skeleton `1.54 MiB`)*
     * `llama.cpp` (`libai-chat.so` + `libomp.so`, `7b6f97fc`): **`10.61 MiB` MEASURED** *(was `10.09 MiB` on `225a5345`)*
     * `requery:3.49.0` (`libsqlite3x.so`): **`1.75 MiB` MEASURED**
     * `LiteRT` native runtime (`libtensorflowlite_jni.so`): **`4.27 MiB` MEASURED**
     * `OpenCV Minimal` (`core` + `imgproc` + `photo` static → `libdailytool_inpaint.so`): **`0.91 MiB` MEASURED** *(raw delta `32.74 → 33.65 MiB`)*
     * `PDFium` (`chromium/8230` / `162.0.8230.0`, non-V8, + `libdailytool_pdfium.so`): **`+6.47 MiB` MEASURED** *(raw delta `33.65 → 40.12 MiB`; replaces rejected PDFBox-Android `+5.59 MiB` un-excluded)*
     * `ML Kit Text Recognition Latin (Bundled)`: **`12.59 MiB` MEASURED** *(raw delta `20.15 → 32.74 MiB`)*
     * **Base APK Sum:** **`40.12 MiB` MEASURED (before Phase 2 UI/skills)** *(leaves **`9.88 MiB`** headroom under `50 MiB` ceiling!)*
  2. **Play Download Size Budget (`bundletool get-size total`, `arm64-v8a`, compressed transfer):**
     * **Current measured skeleton base + Phase 2 estimated compressed additions:**
       * Current skeleton `base` Play DL: **`7.43 MiB` MEASURED**
       * `OpenCV Minimal` (`0.91 MiB` raw): **`+0.34 MiB` MEASURED** (`base` `13.85 → 14.19 MiB`, `base,image_models` `28.29 → 28.63 MiB`)
       * `PDFium` (`chromium/8230`, non-V8): **`+3.25 MiB` MEASURED** (`base` `14.19 → 17.44 MiB`, `base,image_models` `28.63 → 31.88 MiB`; replaces rejected PDFBox-Android `+5.52 MiB`)
       * `ML Kit Latin Bundled` (`12.59 MiB` raw): **`+5.50 MiB` MEASURED** (`base` `8.35 → 13.85 MiB`, `base,image_models` `22.79 → 28.29 MiB`)
       * **Estimated v1.0 `base` Play DL:** **`~19.6–26.8 MiB`**
     * **Proposed Install-Time Play Download Budget (`base` + `:image_model_pack`): `<= 45 MiB`**
       * Sum: `~19.6–26.8 MiB` (`base` est.) + **`14.44 MiB` MEASURED** (`:image_model_pack`) = **`~34.1–41.3 MiB` ESTIMATED** (leaves `~3.7–10.9 MiB` headroom below `45 MiB`).
     * **Proposed Total Play Download Budget incl. Fast-Follow `:ai_model_pack`: `<= 1.2 GiB` (`1,228.8 MiB` / `1.288 GB` decimal; self-imposed target)**
       * With `Q4_K_M` (`~1,049.9 MiB` est. compressed): **`~1,084.0–1,091.2 MiB` (`1.059–1.066 GiB` / `1.137–1.144 GB`) ESTIMATED** (`~138–145 MiB` / `11–12%` headroom below `1.2 GiB`; raised from `1.10 GiB`, which left only `~3%` margin).
       * With `Q3_K_M` (`868.70 MiB` measured compressed): **`~902.8–910.0 MiB` (`0.882–0.889 GiB` / `0.947–0.954 GB`) ESTIMATED** *(skeleton measured: `890.57 MiB` / `0.870 GiB`)*.
  3. **Google Play Asset Delivery Limits Check** *(per Google Play Console Help size-limit table: [`support.google.com/googleplay/android-developer/answer/9302563`](https://support.google.com/googleplay/android-developer/answer/9302563) — compressed download size; games-program exceptions do not apply):*

     | Limit Category | Google Play Limit | DailyTool Pack / Total | Fits? |
     | :--- | :--- | :--- | :--- |
     | **Base module** | `200 MB` | `~19.6–26.8 MiB` (`~20.6–28.1 MB`) est. (`7.43 MiB` measured) | **Yes** (~`86–90%` headroom) |
     | **Individual asset pack (any mode)** | `1.5 GB` | `:ai_model_pack` `Q4_K_M` `1.041 GiB` / `1.117 GB` raw (`~1.101 GB` est. DL); `:image_model_pack` `15.61 MiB` raw (`14.44 MiB` DL). **Tier 2 3B model (`~1.95 GB`) exceeds `1.5 GB` — needs two packs or SAF import.** | **Yes** (v1.0); **No** (3B single pack) |
     | **Cumulative install-time total** | `4 GB` | `~34.1–41.3 MiB` (`~35.7–43.3 MB`) est. (`22.94 MB` measured) | **Yes** (~`99%` headroom) |
     | **Cumulative fast-follow + on-demand total** | `4 GB` *(games-program exceptions do not apply)* | `~1.10 GB` (`Q4_K_M` est.) / `0.91 GB` (`Q3_K_M` measured) | **Yes** (~`72.5%` headroom) |

     *Note:* Downloads over `200 MB` trigger a non-blocking Play Store mobile-data warning recommending Wi-Fi (applies to the fast-follow `:ai_model_pack`, not the `~34–41 MiB` install-time download).
  4. **Total Uncompressed Device Footprint (Install + Fast-Follow):** Base APK (`~39.8–46.8 MiB` est.) + `:image_model_pack` (`15.61 MiB` measured) + `:ai_model_pack` (`881.6–1,065.6 MiB` measured) = **`~937–1,128 MiB` (`~0.915–1.102 GiB` / `~0.983–1.183 GB`)** *(SAF sideloaded users import `.gguf` separately)*.

### Phase 0 Conditional Sign-Off Gates $\rightarrow$ Task 8 Complete; Phase 2 Pre-Task 4.4 Active
* **Task 8 signed off:** Routing uses the deterministic `SkillRegistry` pipeline (exit bar met in sealed round 2); `Q4_K_M` is the locked v1.0 default (`Q3_K_M` optional low-RAM fallback; not compared on content tasks). Document chunking, content-task `repack` comparison, length control, and `> ~5 s` UX remain mandatory in **Pre-Task 4.4**.

### Phase 1: Core Framework & Engine (Weeks 3–5) — COMPLETE (`phase1-done`)
> **Execution Order:** Task 1 (cleanup) $\rightarrow$ Task 2 (modules + debug source-set move) $\rightarrow$ Task 3 (LiteRT swap) $\rightarrow$ Task 4 (`:image_model_pack`) $\rightarrow$ remaining Phase 1 tasks.
> **Old $\rightarrow$ New Task Mapping:** old Task 3 $\rightarrow$ Task 1, old Task 7 $\rightarrow$ Task 2, old Task 1 $\rightarrow$ Task 3, old Task 2 $\rightarrow$ Task 4; Tasks 5–9 unchanged.

1. [x] **Phase 1 Cleanup & Room Removal** *(no file moves/renames here)*: Deleted `Spike4RoomTest.kt`, `androidx.room` dependencies + unused `ksp` plugin, and `ExampleUnitTest.kt`; stripped Room calls/imports from `Spike4Fts5Benchmark.kt`, `Fts5SpikeSection.kt`, and `SpikeLabScreen.kt`. Kept `MemoryTelemetry`, `Spike4Fts5Benchmark`, `SyntheticDocumentGenerator`, `Fts5SpikeSection`, and `spike5/` as debug tools (pin `com.github.requery:sqlite-android:3.49.0`; consider vendoring the AAR in-repo for offline reproducibility).
2. [x] **Set up clean multi-module Gradle architecture** (`:core:common`, `:core:designsystem`, `:core:storage`, `:core:modeldelivery`, `:engine:llm`, `:engine:image`, `:engine:document`, `:domain:skills`, `:feature:studio`):
   * **Move production code into target modules (no `"spike"` package names in production):** Migrated `SkillExecutionResult`/`RecoveryAction` into `:core:common`; theme (`Color`, `Theme`, `Type`) into `:core:designsystem`; `AmountQueryNormalizer` (renamed `.spike4` $\rightarrow$ `.core.storage`) + `requery-sqlite-android` into `:core:storage`; `ModelDeliveryManager`/`PadModelDeliveryManager`/`SafModelImporter`/`PadPackInspector` + PAD deps into `:core:modeldelivery` (`:ai_model_pack` remains wired on `:app` `assetPacks`); `LlmEngine`/`LlamaCppEngine`/`MmapProbeResult`/`com.arm.aichat.*`/native `cpp` (`llama.cpp` + `ai_chat.cpp`) into `:engine:llm`; `ImageSegmenterEngine` (MediaPipe untouched until Task 3)/`CanvasTransformTool`/`PassportModels` into `:engine:image`; `PassportPhotoSkill` into `:domain:skills`; created `:engine:document` and `:feature:studio` skeleton modules.
   * **Isolate Spike Lab & debug-only harnesses into `app/src/debug/` (`src/testDebug/`):** Moved `SpikeLabScreen`, `SpikeTab`, spike UI sections (`Fts5SpikeSection`, `PadStatusSection`, `PassportSpikeSection`, `ToolCallingSpikeSection`, `StatusCard`), `MemoryTelemetry` (`telemetry/` collector + `MemoryTelemetryCard` UI — **debug-only, NOT in `:core:common`**), `SyntheticPortraitGenerator`, `spike4/` (`Spike4Fts5Benchmark`, `SyntheticDocumentGenerator`), and `spike5/` (`Spike5BenchmarkRunner`, `Spike5Evaluator`, `Spike5GrammarAndPrompts`) into `debug` source sets with a clean `AppRootContent` split (`src/debug` vs `src/release`).
   * **Verification:** `19/19` JVM unit tests pass across all modules; `:app:assembleRelease` + `:app:verifyReleaseNoInternetPermission` pass; `apkanalyzer dex packages` confirmed zero Spike Lab, benchmark, synthetic fixture, or telemetry classes in release APK; release APK size **`73,545,357` B (70.14 MiB) $\rightarrow$ `73,152,141` B (69.76 MiB)** (`-393,216` B / `-384.0` KiB); Redmi Note 10 Lite (`debug`) verified `qwen2.5-1.5b-instruct-q3_k_m.gguf` SAF load (`6325 ms`), prompt generation, and 12 MP `IMG_20240325_190947461.MP.jpg` US Passport run (`1561 ms`, `58.3 KB @ Q=95`).
3. [x] **Migrate segmentation from `com.google.mediapipe:tasks-vision` to plain LiteRT (`com.google.ai.edge.litert:litert:1.4.2`)** *(1.4.2 chosen because `litert 2.3+` needs Kotlin 2.4 metadata — revisit in dependency-upgrade task; replaced MediaPipe + GPU toggle; added `SegmentationModelLoader` interface for Task 4; 2x mipmap + aspect-preserving `256x256` letterbox/un-letterbox + 6-class softmax confidence output `SegmentationMaskResult`; release APK `73,152,141` B $\rightarrow$ `57,023,817` B / `-15.38 MiB` net [`-15.91 MiB` isolated LiteRT swap], `libtensorflowlite_jni.so` `4.27 MiB` `0x4000`-aligned, no `INTERNET`/`datatransport`, Redmi signed release 12 MP `1154 ms` cold / `1102 ms` warm).*
   * **Known Limitation (LiteRT Mask Patchiness):** On the seated-man photo (light jeans on light background), the LiteRT `1.4.2` mask is patchy in the jeans area. **Revisit in the dependency-upgrade task:** (1) upscale class probabilities before applying the alpha ramp (as MediaPipe did), (2) try LiteRT 2.x, and re-check this photo then.
4. [x] **Move `selfie_multiclass_256x256.tflite` (`15.61 MiB`) out of `app/src/main/assets/` into a dedicated small install-time asset pack (`:image_model_pack`, NOT `:ai_model_pack`)** *(created `:image_model_pack` with `packName="image_models"`, `deliveryType="install-time"`, `BundleConfig.pb` keeping `.tflite` in `uncompressed_glob`, gitignored `.tflite`, and `image_model_pack/README.md`; removed `app/src/main/assets/` and kept a gitignored copy in `app/src/debug/assets/` for Spike Lab APK builds, cleared automatically on `bundleDebug`; added `PlayAssetPackSegmentationModelLoader` implementing `SegmentationModelLoader` with `STORAGE_FILES` + `AssetManager.openFd` zero-copy `FileChannel.map` and load-time reporting; added `SegmentationModelState`, `SegmentationModelUnavailableException`, and `RecoveryAction.MODEL_PACK_UNAVAILABLE` for non-crashing missing-model handling; `27/27` JVM unit tests pass; release APK `57,023,817` B [`54.38 MiB`] $\rightarrow$ `40,668,208` B unsigned [`38.78 MiB`] / **`40,685,687` B signed [`38.80 MiB`, `-15.58 MiB`]**; targeted `arm64-v8a` release base splits **`40,297,575` B [`38.43 MiB`, `-15.95 MiB`]**; `image_models-master.apk` **`16,380,275` B [`15.62 MiB`]** storing `.tflite` uncompressed [`Stored`, `0%`]; zero `.tflite` in release/debug `base-master*.apk`; `verifyReleaseNoInternetPermission` PASS, merged release manifest has no `INTERNET`, all 5 `arm64-v8a` `.so` libs `0x4000`-aligned; Redmi Note 10 Lite `bundletool 1.18.3` debug bundle installed `split_image_models.apk`, loaded via `PAD install-time APK_ASSETS openFd mmap (image_models)` in `1 ms` [`init=59 ms`], and matched Task 3 outputs bit-for-bit on SHA-256 across all 4 photos: `IMG_20240325_190947461.MP.jpg` 12 MP `1276 ms` cold / `1171 ms` warm [`58.2 KB`], `Large size.jpg` 14.88 MP `894 ms` [`75.7 KB`], `WithSpecsSideAngle.jpg` `402 ms` [`70.8 KB`], `SimpleStraight.jpg` `384 ms` [`51.2 KB`]; API 36 emulator verified missing-pack `base`-only install shows `Model Missing` + `Partial failure (MODEL_PACK_UNAVAILABLE)` with zero crash, and plain `app-debug.apk` run [no `bundletool`] works via `AssetManager openFd mmap` [`load=1 ms`, `775 ms` synthetic 12 MP] provided the gitignored copy exists in `app/src/debug/assets/` — **signed off by user; note: the release-bundle photo run is deferred until a production screen exists and must be repeated after R8**).*
5. [x] **Enable R8 (`isMinifyEnabled = true`, `isShrinkResources = true`)** with keep rules for `llama.cpp`, `requery`, `LiteRT`, and Play Asset Delivery, and re-verify release APK size and Redmi runtime *(configured `isMinifyEnabled = true` + `isShrinkResources = true` on `release`; narrowed `:engine:llm/consumer-rules.pro` to `-keepclasseswithmembers class com.arm.aichat.** { native <methods>; }` so `com.arm.aichat.internal.InferenceEngineImpl` is preserved; left `app/proguard-rules.pro` empty beyond AAR consumer rules for `litert:1.4.2`, `sqlite-android:3.49.0`, and `asset-delivery-ktx:2.2.2`; added `staging` build type [`initWith(release)`, debug signing key, `matchingFallbacks += "release"`, `src/debug/java` + `src/debug/assets`, `useLegacyPackaging = false`]; verified `release` APK **`40,668,208` B $\rightarrow$ `19,053,657` B [`18.17 MiB`, `-20.61 MiB` / `-53.1%`]**, `classes*.dex` **`22,580,220` B $\rightarrow$ `1,387,840` B [`1.32 MiB`, `-93.9%`]**, `resources.arsc` **`485,708` B $\rightarrow$ `72,696` B [`-85.0%`]**, `app-staging.apk` `36,355,926` B [`classes.dex` `2,292,768` B], `mapping.txt` saved for `release` [`14,906,647` B] and `staging` [`29,062,937` B], `verifyReleaseNoInternetPermission` & `verifyStagingNoInternetPermission` PASS, zero debug-tool classes in `release` DEX/`mapping.txt` [`3,110` matching entries in `staging`], all 5 `arm64-v8a` `.so` libs `0x4000`-aligned; **Redmi Note 10 Lite `staging` verification:** FTS5 100-page suite `SQLite 3.49.0 FTS5=true` index `10.48 ms` [was `15.24 ms`], kw `p50/p95=242/343us` [was `296/448us`], phrase `233/353us`, prefix `264/340us`, invoice regex `333/431us`, currency regex `780/1011us`, all hard cases identical; 12 MP `IMG_20240325_190947461.MP.jpg` `58.2 KB @ Q=95` cold **`1378 ms`** [Task 3 release `1154 ms`, Task 4 debug bundle `1276 ms`] / warm **`1171 ms`** [Task 3 `1102 ms`, Task 4 `1171 ms`], `load=4ms, init=171ms, mmap=true`; `Q4_K_M` SAF load **`9882 ms`** [Spike 5b.4 `repack=ON`: `9536.2 ms`], free-form Spike 1 prompt [no GBNF] returned valid JSON payload `{"skill": "skill_create_passport_photo", "bg": "white", "max_kb": 240}` wrapped in markdown fences [`TTFT=1435 ms`, `decode=3833 ms`, `total=5268 ms`]; logcat clean — zero `ClassNotFoundException`, `NoSuchMethodError`, `UnsatisfiedLinkError`, `NoClassDefFoundError`, `SerializationException`, or reflection errors — **signed off by user**).*
   * **Standing R8 Rule:** Any new library using reflection, serialization, or JNI (`kotlinx.serialization`, PDFBox, ML Kit, OpenCV) **requires an R8 `staging` test on the Redmi before its task is closed**. **Never use class `simpleName` or reflection names for logic, UI text, or stored data (R8 obfuscates them).**
   * **Release Mapping & Build Hygiene:** Archive `app/build/outputs/mapping/release/mapping.txt` for **every shipped release**; the **`staging` build is never uploaded to Play**.
   * **Permission & Size Clarifications:** PAD adds **`FOREGROUND_SERVICE`** and **`FOREGROUND_SERVICE_DATA_SYNC`** (not network permissions; `INTERNET` remains absent). The **`18.17 MiB`** release APK size is for the current skeleton app only — **NFR-04 stays at `50 MiB`** until real features (OpenCV, ML Kit, PDFBox, UI) are added.
6. [x] **Add `Verify16KbAlignmentTask` (`verifyRelease16KbAlignment`) to `app/build.gradle.kts`** wired to `assembleRelease`, `bundleRelease`, `packageRelease`, and `check` so any release `.so` with `PT_LOAD` alignment `< 0x4000` fails the build *(implemented in Kotlin using `RandomAccessFile`/`ByteBuffer` — no `readelf` dependency — scanning `merge*NativeLibs` filtered by variant `ndk.abiFilters` [`arm64-v8a`] and wired to `package*`, `assemble*`, `package*Bundle`, `bundle*`, and `check` for both `release` and `staging`; PASS on all 5 `arm64-v8a` `.so` libs [`0x4000, 0x4000, 0x4000`]; negative proof with temporary 4 KB-aligned `app/src/release/jniLibs/arm64-v8a/libtest_4kb.so` [from `sqlite-android:3.45.0`] FAILED `verifyRelease16KbAlignment` exit `1` naming `arm64-v8a/libtest_4kb.so: PT_LOAD[0] p_align=0x1000, PT_LOAD[1] p_align=0x1000, PT_LOAD[2] p_align=0x1000 (< 0x4000)`, then PASSED exit `0` after removal; `:app:check --dry-run` confirmed `verifyRelease16KbAlignment` and `verifyStaging16KbAlignment` wired; **`llama.cpp 7b6f97fc` bump result (non-debuggable Redmi `staging`, `Q4_K_M`, `repack=OFF`, `n_ctx=2048`, `n_batch=512`, GBNF + prompt-state save/restore, model staged via `getExternalFilesDir(null)/spike5_models/`):** same load (`3,412.7 ms` vs `3,471.6 ms` Spike 5b), prefill (`sysEval = 41,639.5 ms` vs `42,029.0 ms`), and decode (`6.58 tok/s`, follow-up `6.46 tok/s`, vs `6.24 tok/s` Spike 5b); first-prompt `TTFT = 1,952.7 ms` (post-restore follow-up `1,249.8 ms`) is **within the range seen in Spike 5c (`933–2,798 ms` on `Q4_K_M repack=OFF`) — not a regression (different prompt and build)**; `saveSystemPromptState = 22.79 MiB` in `47.10 ms` / `free+rec+restore = 120.22 ms` [`restoreState = 9.05 ms`]; fresh-process Combined `Q4_K_M + repack=OFF + FREE_CTX + 12 MP`: **`Peak Total PSS = 1,353.1 MiB`** [vs `1,271.2 MiB`, `+81.9 MiB`], `Peak RssAnon = 326.3 MiB` [vs `277.3 MiB`, `+49.0 MiB`], **`Peak VmHWM = 1,372.9 MiB`** [vs `1,359.3 MiB`, **`+13.6 MiB`**, `368.1 MiB` headroom below `1,741 MiB`]; logcat clean — zero R8/JNI/serialization errors — **signed off by user**).*
7. [x] **Reconcile NFR-04 and NFR-05** *(signed off by user)*: Base APK `<= 50 MiB` (`18.17 MiB` measured skeleton; `~39.8–46.8 MiB` est. v1.0) AND Play download size via `bundletool 1.18.3 get-size total` (`arm64-v8a`: install-time **`21.87 MiB` measured / `~34.1–41.3 MiB` est. $\rightarrow$ budget `<= 45 MiB`**; total w/ fast-follow **`890.57 MiB` [`0.870 GiB`] measured on `Q3_K_M` / `~1,084–1,091 MiB` [`1.059–1.066 GiB`] est. on `Q4_K_M` $\rightarrow$ self-imposed budget `<= 1.2 GiB`**); verified Google Play size limits (`answer/9302563`: `200 MB` base module, `1.5 GB` per pack, `4 GB` install-time, `4 GB` fast-follow + on-demand; Tier 2 3B `~1.95 GB` needs two packs or SAF import); reconciled `minSdk = 28` (excludes Android 8.1/API 27 & older, `~2–3%` globally — `UNVERIFIED`, check in Play Console) / `targetSdk = 37` (exceeds API 36 requirement, target-API date `UNVERIFIED` — check in Play Console; 16 KB page-size enforcement **February 1, 2027**).
8. [x] **Implement `:domain:skills` `SkillRegistry` + `:engine:llm` (`LlmEngine`, `LlamaCppEngine` locked to `Q4_K_M`, `use_extra_bufts=false`, `n_ctx=2048`, `n_batch=512`, `freeContext()`, `unload()`, `SkillDispatcher`) — SIGNED OFF (routing exit bar met in sealed round 2; `Q4_K_M` v1.0 default, `Q3_K_M` optional low-RAM fallback [not compared on content tasks]):**
   * **Routing model retired (Task 8 Step 4 decision):** Routing no longer uses the SLM; Qwen (`2.5-1.5B-Instruct`) is **lazy-loaded for content tasks only** (summary, document Q&A, patch text) and **unloaded after**. The **routing prompt and its on-disk prompt-state cache are no longer a Task 8 requirement** (kept only as a historical/debug artifact in `RegistryPromptAndGbnfGenerator` and `Task8Step4Runner`). **Image tools do not need the model pack** (important for Model-Pending onboarding, Task 5.2).
   * **Ordered Task 8 implementation ladder (build in this exact sequence BEFORE running the sealed 40-prompt test):**
     1. **`SkillRegistry` (`:domain:skills`) + Kotlin pre-router + slot-completeness gate + `tool_unsupported`:** Single source of truth per skill (keywords/synonyms incl. Hinglish, required/optional slots with defaults, allowed values, color-name $\rightarrow$ hex & passport preset tables, unsupported notes). Drives deterministic pre-routing, slot-completeness checking (deciding whether to ask for clarification or decline via `tool_unsupported`), and prompt/GBNF generation.
        * *Progress — Step 2, 2b & 2c of 7 (committed on branch `feat/phase1-task8-skill-registry`, NOT marked done):* Deterministic pure-Kotlin router & slot gate in `:domain:skills` under `registry/router/` (`TextNormalizer.kt`, `IntentClassifier.kt`, `RoutingResult.kt`, `SlotExtractor.kt`, `SlotCompletenessGate.kt`, `SkillPreRouter.kt`) — zero Android deps, no LLM yet. Step 2b added filler/article/punctuation normalization, basic plural stemming, edit-distance-1 typo tolerance (`>=5` letters), Hinglish variants (`hatao`/`hata do`/`hatado`, etc.), weak-keyword corroboration (`top`, `spot`), `"change the background"` -> `NeedClarification(skill_remove_background)`, explicit-specs-beat-presets rule for passport-like commands -> `skill_resize_compress_photo`, `"visa picture"` variants, and `IntentClassifier` fallback interface (called on `NoConfidentMatch`, tested with fake). Step 2c added optional `background_color` to `skill_resize_compress_photo` (segments foreground before resizing when set; reused in Command tab executor), passport `width`/`height` override extraction (`llmVisible = false`), explicit-spec fallback routing when no keyword matches (e.g., `"120x120 with white background"`), and a generic unused-slot check in `SkillPreRouter` returning `NeedClarification` instead of silently dropping unsupported extracted values. Regression fixture suite (`RouterRegressionTest` — **NOT sealed, NOT accuracy**): **54/54** (`SKILL 33/33`, `AMBIGUOUS 12/12`, `OUT_OF_SCOPE 6/6`, `UNSUPPORTED 3/3`). Debug-only `Command` tab in Spike Lab (`app/src/debug/.../CommandLabSection.kt`).
     2. **Optional GBNF parameters + Kotlin defaults:** Generate compact GBNF grammars from `SkillRegistry` where non-required parameters are optional (`~15`-token outputs) and `SkillValidator` populates canonical Kotlin defaults.
        * *Progress — Step 3 of 7 (committed on branch `feat/phase1-task8-skill-registry`, NOT marked done):* Pure-Kotlin `RegistryPromptAndGbnfGenerator` added in `:domain:skills` under `registry/prompt/` (models `PromptExample` and `GeneratedPromptBundle` in `registry/model/PromptModels.kt`; no native changes, model not run yet). Locks `llmVisible = true` strictly to `preset_id`, `focus_section`, `query`, `replacement_text`, and the two meta tools' string/string[] slots (`tool_ask_clarification` ordered `question`, then `options`) — zero pixel/hex/number/color slots exposed. Generates deterministic `(category, id)`-ordered system prompt (`2,841 chars`, `~711 est. tok` vs `830` Spike 5 baseline -> **`-119 tok`**, `SHA-256 = ba3ac8e6...dc01f`), tool-call GBNF (`2,412 B`, optional slots, `tool_unsupported`, `2..4` options on `tool_ask_clarification`), and classification-only GBNF (`258 B`).
     3. **Skill-token confidence gate:** Reject low-confidence SLM dispatches and escalate to clarification.
        * *Progress — Step 4 of 7 (on-device experiment measured on Redmi Note 10 Lite `staging`, `Q4_K_M`, `repack=OFF`, `n_ctx=2048`, `n_batch=512`, `llama.cpp 7b6f97fc`; committed; experiment code stays off by default; Task 8 NOT marked done):* Added native `classifyWithGrammarNative` (exact branching grammar-trie log-probabilities, `sumProb=1.0000` on all 40 prompts, zero JNI/R8 errors) + debug-only `Task8Step4Runner`. **The 40-prompt practice set is USED UP (do NOT tune rules on it and call it accuracy).**
          * **Prefill / state (measured):** Cls-only prompt (`1,233 chars`, `~309 est. tok`, no examples) = **`14.28 s`** prefill / **`7.30 MiB`** state (`8.1 ms` save); Step 3 tool prompt (`2,841 chars`, `~711 est. tok`) = **`32.09 s`** prefill (vs `~42 s` Spike 5 baseline) / **`18.71 MiB`** state (`14.3 ms` save).

          | Pipeline (40 Practice Prompts, Used Up) | Overall | `CLEAR` (20) | `OUT-OF-SCOPE` (8) | `AMBIGUOUS` (12) | Latency |
          | :--- | :--- | :--- | :--- | :--- | :--- |
          | **Router alone** (`Dispatch=16, Clarify=7, Unsup=6, NoMatch=11`) | `26/40` (`65.0%`) | `15/20` | `6/8` | `5/12` | `< 10 ms` |
          | **Router + chips alone** (`NoConfidentMatch -> ask`) | **`32/40` (`80.0%`)** | **`16/20`** | **`6/8`** | **`10/12`** | **`< 10 ms`** |
          | **Cls-only model alone (all 40)** | `19/40` (`47.5%`) | `13/20` | `2/8` | `4/12` | `avg 3,153.0 ms` / `p50 3,050 ms` |
          | **Cls-only on non-dispatched (`n=24`)** | `6/24` (`25.0%`) | — | — | — | — |
          | **Combined (Router + Cls @ `t=0.5`)** | `33/40` (`82.5%`) | — | — | `ambig->ask 7/12` | `+3.15 s` on `11` fallbacks |
          | **Combined (Router + Cls @ `t=0.6 / 0.7 / 0.8`)** | `32/40` (`80.0%`) | — | — | `ambig->ask 9/12` | `+3.15 s` on `11` fallbacks |
          | **Combined (Router + Cls @ `t=0.9`)** | `31/40` (`77.5%`) | — | — | `ambig->ask 9/12` | `+3.15 s` on `11` fallbacks |
          | **Full tool-call grammar (`40/40` valid JSON)** | `22/40` (`55.0%`) | `17/20` | `1/8` | `4/12` | `TTFT 1,572 ms` / `tot 4,412 ms` |

          * **Conclusion:** **`1.5B classifier not adopted.`** Router + chips alone (`32/40`, `< 10 ms`) matches the model-assisted pipeline at `t=0.6..0.8` (`32/40`, `+3.15 s`) and trails `t=0.5` (`33/40`) by only 1 prompt (`+2.5 pp`).
          * **Architecture Decision:** **Router + slot gate + action chips is the primary dispatch path (the plan's own fallback). Qwen (`2.5-1.5B-Instruct`) is reserved for content tasks (summaries, document Q&A, patch text).**
     4. **UI action / refinement chips:** Surface structured clarification and refinement chips in Compose.
        * *Progress — Step 4b & Step 5 of 7 (committed on branch `feat/phase1-task8-skill-registry`, NOT marked done):* Pure-Kotlin `SuggestedActions` (`registry/model/SuggestedActionModels.kt`, `registry/router/SuggestedActions.kt`) provides file-type chips (`IMAGE`: 5 actions; `DOCUMENT`: 3 actions; `UNKNOWN`: all 8) and `startSkill(skillId, prompt)` via `SlotCompletenessGate`. `SkillPreRouter.route(...)` enforces `FileKind` guards (image files never dispatch document skills and vice versa), hardens generic synonyms into corroborated `weakKeywords` (`scale to`, `paint`, `tint`, `studio background`, `is there any`, `mentioned`, `wording`), and returns `NeedClarification` with chips on `NoConfidentMatch`. Debug `Command` tab (`CommandLabSection.kt`) renders tappable action and option chips. Step 5 added pure-Kotlin typed execution requests (`registry/model/ExecutionRequestModels.kt`, `registry/request/SkillExecutionRequest.kt`, `registry/request/SkillRequestBuilder.kt`) validating slots, applying defaults, converting units at 300 DPI, and returning clear errors for invalid values (no new executors wired yet).
   * **Retire old static prompts after Task 8 prompt lands:** Delete the retired 25/29 prompt lists and hand-written `SYSTEM_PROMPT`/GBNF from `Spike5GrammarAndPrompts.kt` **after** the `SkillRegistry`-generated prompt/GBNF lands (keeping `Spike5BenchmarkRunner` and `Spike5Evaluator` as debug tools).
   * **Task 8 exit criteria on the fresh sealed 40-prompt set (written by user, not yet shown to agent; bar set BEFORE running):**
     * **At most `1` wrong dispatch in `40`**
     * **`>= 75%` of `CLEAR` commands handled without chips**
     * **Every vague (`AMBIGUOUS`) command reaches a question or chips**
     * **Routing latency:** **`< 50 ms`** (NFR-03; deterministic router + slot gate + chips, zero LLM).
   * **Task 8 Sealed 40-Prompt Result (COMMIT `c5d3851`, READ-ONLY, `FileKind.UNKNOWN`, NO TUNING — SET IS NOW USED UP; Task 8 NOT marked done):**
     * **Overall verdict: `FAIL` (2/4 criteria passed, 2/4 failed):**
       * Wrong dispatches: **`2/40`** (`FAIL`, bar `<= 1`) — `#1`, `#11` dispatched `skill_resize_compress_photo` instead of `skill_create_passport_photo` (**0** wrong dispatches on vague/unsupported).
       * `CLEAR` commands without chips: **`15/31` (`48.4%`)** (`FAIL`, bar `>= 75%`; `15/28` / `53.6%` excluding 3 scene-background prompts `#14`, `#24`, `#34` whose table labels conflict with unsupported-scene rules).
       * Vague (`ask`) reaching question/chips: **`9/9` (`100%`)** (`PASS`, bar `100%`).
       * Routing latency: **`avg 2.76 ms` / `max 42.73 ms`** cold JVM first call, warm `0.45–6.00 ms` (`PASS`, bar `< 50 ms`).
     * Strict `PASS`: **`24/40`**. Failure buckets: 2 passport-vs-resize misses (`#1`, `#11`), 1 Hinglish `"se kam"` false-positive unsupported trigger (`#12`), 3 scene-background label mismatches (`#14`, `#24`, `#34`), 7 missing keyword/Hinglish synonyms (`#5`, `#8`, `#18`, `#25`, `#27`, `#33`, `#38`), 1 missing platform preset (`#2` WhatsApp), 2 paragraph-index extraction gaps (`#9` `"2nd para"`, `#29` `"opening para"`/`"sheet 1"`). Subtle slot misses on PASS rows: `#7`, `#17`, `#28`, `#37`.
     * **Recount with corrected labels (for record only — `#14`, `#24`, `#34` unsupported/ask; `#2` ask accepted; `c5d3851` unchanged):** **`PASS 28/40`**, **`WRONG_DISPATCHES 2/40`** (`#1`, `#11` — still `FAIL` vs `<= 1`), **`CLEAR_NO_CHIPS 15/27 (55.6%)`** (still `FAIL` vs `>= 75%`), **`ASK_OR_UNSUP 13/13 (100%)`** (`PASS`).
   * **Post-Round-1 General Router Fixes (committed on `feat/phase1-task8-skill-registry`; Task 8 NOT marked done):**
     * Explicit-spec fallback (size/ratio/KB with no skill keyword) now shows confirmation chips (`"Resize ..."` / `"Make a passport photo"`) instead of silently dispatching; passport-like cues (`portal`, `embassy`, `consulate`, `govt`, `government`, `visa`, `passport`, `biometric`, `id photo`/`pic`/`picture`, `application`) route to `skill_create_passport_photo` or ask for country (never generic resize).
     * Unsupported-table ordering: dimensions/file sizes parsed first; `amount_range_search` requires an explicit amount marker (`rs`, `inr`, `₹`, `$`, `usd`, `eur`, `gbp`, `amount`, `price`, `invoice`, `cost`, `salary`, `value`, `greater than`, `less than`, `more than`) — `"300 kb se kam"` no longer false-triggers.
     * Parser expansion: numeric ordinals (`1st`/`2nd`/`3rd` para), `"opening"`/`"first"`/`"last"` para, `"sheet"`/`"slide"`/`"page"` N, page ranges (`"page 1 to 3"`, `"pages 2-4"` -> `summarize.page_range`, `llmVisible = false`), `focus_section` (`"of the X part/section/clause/chapter"`, Hinglish `"X ka"`), search query cleaning (`"any mention of"`, `"every line with"`, `"how many times X shows up"`, `"ctrl f for"`), and `"offwhite"` in `ColorTable`.
     * Vocabulary families + box+verb rule: search (`ctrl f`, `count`, `occurrences`, `how many times`, `show every line`, `locate`), blemish (`speck`, `stain`, `mole`, `scar`, weak `dot`/`mark`, Hinglish `dabba`/`mitao`), garments (`hoodie`/`hoody`, `sweatshirt`, `pullover`, `kurti`, `saree`/`sari`, weak `shade`), `"break down"`, and 4 coordinates (`[a,b,c,d]`, `a, b, c, d`, `x1= y1= x2= y2=`) + remove/erase/clean/wipe/clear/hatao/mitao verb -> `skill_inpaint_blemish`.
     * Commit `2897ff1`: wired `page_range` (`PageRange(startPage, endPage)`, validated `>= 1` and `start <= end`) into `SkillExecutionRequest.SummarizeDocument`, and added visible `RequestBuildResult.Valid.warnings` for any non-null extracted slot not carried by the target request (no silent drops).
   * **Task 8 Sealed Round 2 Result (COMMIT `2897ff1`, router unchanged from `b8f8986`, READ-ONLY, `FileKind` per attached column, NO TUNING — SET IS NOW USED UP; Task 8 NOT marked done):**
     * **Overall verdict: `PASS` on all 4 criteria (routing exit bar met):**
       * Wrong dispatches: **`0/40`** (`PASS`, bar `<= 1`).
       * `CLEAR` commands without chips: **`17/21` (`81.0%`)** (`PASS`, bar `>= 75%`; `0` `PASS*` — all 17 dispatched CLEAR rows had complete, accurate slots).
       * `OUT-OF-SCOPE` matched: **`7/7` (`100%`)** (`translate`, `blurred_or_scene_background` x2, `email_send`, `transparent_background`, `zip_compress`, `amount_range_search`).
       * Vague (`AMBIGUOUS`) reaching question/chips: **`12/12` (`100%`)** (`PASS`, bar `100%`).
       * Routing latency: **`avg 2.98 ms` / `max 42.96 ms`** (`PASS`, bar `< 50 ms`).
     * Strict `PASS`: **`36/40` (`90.0%`)**. The **4 failures** (recorded as-is from round 2):
       * `#1` (`"shrink it for the college application portal under 100kb"`, `IMAGE`, `CLEAR`, exp `resize_compress_photo`): narrowed to `NeedClarification(skill_create_passport_photo, missing=[preset_id])` — weak keywords `"application"`/`"portal"` were corroborated by `max_kb=100` and beat shorter `"shrink"` under `longest_match`.
       * `#13` (`"1200x900 px bnao aur 350 kb se kam rakho"`, `IMAGE`, `CLEAR`, exp `resize_compress_photo`): `NeedClarification` with confirmation chips (`resize`/`passport`), slots `{width=1200px, height=900px, max_kb=350}` — no resize verb keyword, so explicit-spec safety gate fired as designed (`"se kam"` did not false-trigger unsupported).
       * `#29` (`"4x6 cm krke 60kb me lao exam form ke liye"`, `IMAGE`, `CLEAR`, exp `resize_compress_photo`): `NeedClarification` with confirmation chips (`resize`/`passport`), slots `{width=472px, height=709px, max_kb=60}` — no resize verb keyword, so explicit-spec safety gate fired as designed.
       * `#34` (`"uk travel pic 35x45mm pale grey under 150kb"`, `IMAGE`, `CLEAR`, exp `passport_visa_photo`): `NeedClarification` with confirmation chips (`resize`/`passport`), slots `{width=413px, height=531px, max_kb=150}` — `"travel pic"` is not in `PASSPORT_PHOTO` keywords (and `"pale grey"` was not extracted as `background_color`).
   * **Post-Round-2 Steps (committed separately on `feat/phase1-task8-skill-registry`; Task 8 NOT marked done):**
     * **Weak-cue precedence fix (`2f6c947`):** Explicit resize verbs (`resize`, `compress`, `shrink`, `scale`, `reduce`) outrank weak passport context cues (`portal`, `application`, `govt`, `government`, `govt portal`, `government portal`) unless a preset/country or strong passport identity cue (`passport`, `visa`, `embassy`, `consulate`, `biometric`) is present. Covered by unit tests in `RouterFixesTest`.
     * **Step 6 — Production `LlmEngine` (`15dc4ad`):** Clean `LlmEngine` contract (`load(modelPath)`, `state: StateFlow<LlmState>` with `NotLoaded`/`Loading`/`Ready`/`Error.ModelMissing`/`Error.RuntimeFailure`, `generate(prompt, params): Flow<String>`, `freeContext()`, `unload()`, `prepareForHighResImage(pixelCount)`) and `LlamaCppEngine` locked to `Q4_K_M`, repack OFF (`useExtraBufts = false`), `n_ctx = 2048`, `n_batch = 512`. Lazy backend creation, idle unload timer, `> 8 MP` image unload hook, and single `Mutex` shared with `LiteRtImageSegmenter` in `MainActivity`. `classifyWithGrammar` and routing prompt/state cache are excluded from the production API (debug-only). `LlmEngineTest` (6 tests with fake backend/engine) passes. **On-device `staging` benchmark (Redmi Note 10 Lite `cb4380a0`, `app-staging.apk`, `Task8Step6Runner`, 280-word paragraph + short system prompt):**
       * Missing model check: **`PASS`** (`Error.ModelMissing`, zero crash).
       * Load time: **`3,928.4 ms`** (`Ready(contextActive=true)`).
       * TTFT: **`22,241.2 ms`** (system prompt + 280-word prefill at repack OFF).
       * Total generate: **`35,317.1 ms`**, **`105` tokens**, decode **`7.95 tok/s`**.
       * Peak `VmHWM`: **`1,240,576 kB` (`1,211.5 MiB`)** — well under the `1.7 GB` ceiling.
       * Lifecycle: `freeContext()` → `Ready(contextActive=false)`, `unload()` → `NotLoaded`. (Output was factual and coherent, though 5 bullets despite asking for 2.)
     * **Step 7 — `SkillDispatcher` (`ea044f1`):** Pure-Kotlin `SkillExecutor` + type-safe `SkillDispatcher.Builder` (`Dispatch -> SkillRequestBuilder -> SkillExecutor -> SkillDispatchOutput(skillId, result, warnings)`). Bound Android executors (`executors/ImageSkillExecutors.kt`) for `passport`, `resize/compress` (with optional `background_color` segmentation), and `remove_background`. Unbound skills (`recolor`, `inpaint`, `summarize`, `search`, `patch`) return `PartialFailure("<Skill> is not available yet.")`. Builder warnings are preserved and rendered in `CommandLabSection`, which now runs all dispatches through `SkillDispatcher`. `SkillDispatcherTest` passes.
     * **Verification:** `90/90` JVM unit tests passing (`domain/skills`: 62, `engine/llm`: 8, `engine/image`: 16, `app`: 4); `:app:compileDebugKotlin`, `:app:compileStagingKotlin`, `:app:assembleRelease`, and `:app:verifyReleaseNoInternetPermission` all `PASS`; zero debug/experiment symbols (`Task8Step4Runner`, `Task8Step6Runner`, `CommandLabSection`, `SpikeLabScreen`, `classifyWithGrammar`) in `app/build/outputs/mapping/release/mapping.txt`.
   * **Adopted path (Fallback Promoted):** Because the 1.5B classifier did not beat router+chips (Step 4), the **deterministic `SkillRegistry` keyword router + slot gate + UI action chips is now the primary dispatch path**, with `Q4_K_M` reserved for content tasks.
9. [x] **Implement `:core:modeldelivery` and `:core:storage`** (PAD listener, SAF `.gguf` importer with SHA-256 verification, `SessionCacheManager`, and direct `requery` FTS5 store with `AmountQueryNormalizer`) — **DONE (pending device checks listed under Before First Play Upload):**
   * *Step 1 of 3 (`:core:modeldelivery` complete):*
     * **Privacy:** Set `android:allowBackup="false"`, updated `data_extraction_rules.xml` (`cloud-backup` & `device-transfer`) and `backup_rules.xml` (API 28–30) to exclude `root`/`file`/`database`/`sharedpref`/`external`. Added `VerifyNoAllowBackupTask` (`verifyReleaseNoAllowBackup`, `verifyStagingNoAllowBackup`) next to `VerifyNoInternetPermissionTask` in `app/build.gradle.kts`; proven to fail when `allowBackup="true"` (`NFR-01 Privacy violation: android:allowBackup must be explicitly "false" in merged manifest (found "true")`), passing when `"false"`.
     * **Model Allowlist (`core/modeldelivery/src/main/assets/model_allowlist.json`):** Real SHA-256 hashes & sizes parsed via pure-Kotlin `SimpleJson` (no `org.json` stub issues, fails closed on non-64-hex placeholders):
       * `qwen2.5-1.5b-instruct-q4_k_m.gguf` (`default`, `1,117,320,736` B, SHA-256 `6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e`, `nCtx=2048, nBatch=512, useExtraBufts=false`).
       * `qwen2.5-1.5b-instruct-q3_k_m.gguf` (`low_ram`, `924,455,968` B, SHA-256 `58cb5c05ecef48e82961f1a2be6544145ea26136f69dddda4bbbd092f0e4b993`, `nCtx=2048, nBatch=512, useExtraBufts=false`).
     * **Delivery & SAF pipeline:** Built on `PadModelDeliveryManager` (added injectable `AssetPackClient`, `cancelPack()`, `transferProgressPercent`, `Canceled`, `isNotInstalled`, covering all 8 PAD states) and `PadPackInspector`. Upgraded `SafModelImporter` (pre-copy free-space check: file size + `200 MiB` margin, unique temp file, throttled progress, cancel flag, streaming SHA-256, `HashMismatch` vs `UnsupportedModel` differentiation, atomic `Files.move`, guaranteed temp cleanup on failure/cancel/startup). Added `ModelVerificationMarkerStore` (atomic JSON marker storing size/mtime/hash; cheap startup check checks size & mtime only — never re-hashes on launch). Added `ModelRepository` / `DefaultModelRepository` with a single `StateFlow<ModelState>` (`NotInstalled`, `Downloading`, `AwaitingUserConfirmation`, `Importing`, `Verifying`, `Ready(path, modelId)`, `Error(reason)`).
     * **Verification:** `28/28` JVM unit tests passing in `:core:modeldelivery` (`PadPackInspectorTest`, `ModelAllowlistTest`, `ModelVerificationMarkerStoreTest`, `SafModelImporterTest`, `PadModelDeliveryManagerTest`, `ModelRepositoryTest`). `:app:compileDebugKotlin`, `:app:compileStagingKotlin`, `:app:assembleRelease`, `:app:assembleStaging`, `verifyReleaseNoAllowBackup`, `verifyStagingNoAllowBackup`, `verifyReleaseNoInternetPermission`, `verifyRelease16KbAlignment`, and `verifyStaging16KbAlignment` all `PASS`; zero debug symbols in `release/mapping.txt`.
     * **On-device `staging` verification (Redmi Note 10 Lite `cb4380a0`, `app-staging.apk`):**
       * SAF import of `qwen2.5-1.5b-instruct-q4_k_m.gguf` (`1,065.56 MiB`) streamed smooth progress (`25%` → `64%` → `100%`) with Cancel Import button active; `LlmEngine.load(ready.path)` loaded from `/data/user/0/io.github.premkumar4701.dailytool/files/models/qwen2.5-1.5b-instruct-q4_k_m.gguf` in **`3,189 ms`** (`Total PSS: 1,093.6 MB`, `VmHWM: 1,146.6 MB`, `RssAnon: 135.5 MB`, `RssFile: 984.0 MB`).
       * Full standalone SHA-256 (`Sha256Verifier.computeSha256`, 256 KB buffer): **`3,104 ms` (`343.3 MB/s`)**; toybox `sha256sum`: **`3.59 s`** (`Q4_K_M`) / **`3.24 s`** (`Q3_K_M`).
       * Cold restart confirmed cheap startup marker check enters `ModelState.Ready(qwen2.5-1.5b-instruct-q4_k_m)` immediately even with PAD pack `APP_UNAVAILABLE`.
   * *Step 2 of 3 (`:core:storage` session/cache — **unit-verified; device check pending**):*
     * **Working principles:** Added Section `1.2 Working Principles` (make it work → good → beautiful; finish each step working/error-free and backlog tuning; cheap irreversible decisions now; single Phase 3 UI with debug Command tab as harness).
     * **`SessionCacheManager` (`:core:storage/session/`):** Per-session staging dir under `cacheDir/sessions/<sessionId>/` with streaming 256 KB buffer copies (handles 12 MP photos & 100-page PDFs without loading full files in memory), original SAF file never modified, bounded version history (`maxVersions = 5`) with undo/redo + redo-branch truncation + eviction of oldest versions & thumbnails, downsampled thumbnails (`AndroidThumbnailGenerator`: `BitmapFactory.inSampleSize` + `PdfRenderer` page 0), atomic `session.json` metadata for process-death restore, startup sweep (orphaned `.tmp`, corrupt dirs, stale `> 24 h`, low-storage LRU), zero `Log.*` calls (never logs file names, URIs, or contents).
     * **Non-destructive saving:** `SuggestedFileName` (`name_edited.ext`, sanitized, never matches original) + `saveActiveVersionToUri(...)` for SAF `CreateDocument` (no new permissions on `minSdk 28`). Returns `SaveResult.Saved(uri, suggestedFileName, bytesWritten)` or `SaveResult.Error(Cancelled | InsufficientStorage | WriteFailed | NoActiveVersion)` and always retains staged files until `closeSession()`.
     * **Verification:** `12/12` JVM unit tests passing in `:core:storage:testDebugUnitTest` (`SessionCacheManagerTest`: 7, `SuggestedFileNameTest`: 3, `AmountQueryNormalizerTest`: 2). `:app:compileDebugKotlin`, `:app:compileStagingKotlin`, `:app:assembleRelease`, and `:app:assembleStaging` all `PASS`; zero `Log.*` calls in `:core:storage`; zero debug symbols in `release/mapping.txt`.
     * **Debug harness:** Wired compact `Session Cache Harness` card inside the existing debug Command tab (`SpikeLabScreen.kt` — `Stage 12MP`, `Save SAF`, `Close`, plus auto-staging from `Pick Photo`/`Pick Document`).
     * **Emulator functional check (`spike4_api35_ps16k`, debug build):** **PASS** (stage 12 MP → thumbnail generated → SAF `CreateDocument` suggested `output_edited.jpg` → saved file verified in Downloads with matching bytes `163,624` B → `stagedKept=true` → `Close` → `cacheEmpty=true`, `totalBytes=0`). *Emulator timings are not representative; not claimed as the Redmi device check.*
   * *Step 3 of 3 (`:core:storage` FTS5 document search store — **unit- and emulator-verified; Redmi timings & R8 staging run pending**):*
     * **`SessionSearchStore` (`:core:storage/search/`):** Direct `requery` `SQLiteOpenHelper` (no Room), one ephemeral `search.db` inside each session's staging dir (`SessionCacheManager.getSessionSearchDbFile(sessionId)`), deleted automatically by `closeSession()`, zero cross-session persistence or migrations, zero `Log.*` calls. Schema: `pages(doc_id, page_num, text)` + `pages_fts` (`doc_id UNINDEXED`, `page_num UNINDEXED`, `text`, `norm_tokens`, `unicode61`). Batched `Sequence<DocumentPage>` transactions (`batchSize = 20`) with progress and cancellation. `amount_range` stays in Phase 2.
     * **Query safety & bounded results:** `Fts5QueryBuilder` escapes/quotes every token and uses parameterized `MATCH ?` bindings only (`$ , " * - :` and FTS5 operators `AND OR NOT NEAR` never cause syntax errors). Capped at `100` hits and `200`-char snippets (`truncated` flag included). Supports keyword, exact phrase, prefix (`"stem"*`), and normalized amount search (`AmountQueryNormalizer`, including sentence-end punctuation like `$10,000.`).
     * **Safe regex search:** `RegexSearchSafety` rejects syntax errors, overlong patterns (`> 256` chars), nested/alternating variable-length quantifiers, `.*.*.*`, and backreference+quantifier ReDoS risks (fixed-count quantifiers like `\d{3}` inside `(?:,\d{3})*` are allowed). Extracts guaranteed literal anchors as FTS5 candidate filters when present, else scans `pages`. Guards matching with `CancellableCharSequence` (deadline timeout + cancellation inside `charAt()`).
     * **Verification:** `23/23` JVM unit tests passing in `:core:storage:testDebugUnitTest` (`AmountQueryNormalizerTest`: 2, `Fts5QueryBuilderTest`: 6, `RegexSearchSafetyTest`: 5, `SessionCacheManagerTest`: 7, `SuggestedFileNameTest`: 3). Instrumented `SessionSearchStoreInstrumentedTest` (`2/2` **PASS** on both `spike4_api28` and `spike4_api35_ps16k`, covering `$10,000`, `$10,000.`, `10,000.50`, sentence-end amounts, diacritics, no-match, special characters, result/snippet caps, anchored+unanchored regex, ReDoS rejection, index cancel, and `search.db` deletion on session close):
       * **API 28 emulator (indicative only):** `SQLite 3.49.0`, `indexMs=57.2`, `dbBytes=495,616`, `kwP50Us=520`, `phraseP50Us=355`, `prefixP50Us=481`, `amtP50Us=274`, `rxInvP50Us=479`.
       * **API 35 16 KB emulator (indicative only):** `SQLite 3.49.0`, `indexMs=41.0`, `dbBytes=495,616`, `kwP50Us=781`, `phraseP50Us=624`, `prefixP50Us=1,167`, `amtP50Us=564`, `rxInvP50Us=1,085`.
### Before First Play Upload — Pending Device Checks
* [ ] Task 9 step 1: Real Play Asset Delivery (`internal-testing` track) download/confirmation/cancel/path-resolution check on a physical device.
* [ ] Phase 4: 16 KB page-size runtime verification on a real `arm64-v8a` 16 KB device/emulator (note: `libmlkit_google_ocr_pipeline.so` `PT_LOAD` is `0x4000`, `GNU_RELRO` ends at `0xa57000`).
* [x] Task 9 step 2: Redmi Note 10 Lite `staging` (`master` @ `99d6c0b`) — **PASS**: staged 12 MP in **`35 ms`** (`163,668` B, thumb `5,881` B, `output_edited.jpg`), saved via SAF in **`64 ms`** (`163,668` B, `stagedKept=true`, verified valid `4000×3000` JPEG in Downloads), closed cleanly (`dirs=1`, `freed=170,048` B, `cacheEmpty=true`, `totalBytes=0`).
* [x] Task 9 step 3: Redmi Note 10 Lite `staging` FTS5 timings (100-page / 34,863-word corpus, `SQLite 3.49.0`, `FTS5=true`) — index **`11.89 ms`** (`433,152` B DB), keyword **`p50=245 µs / p95=329 µs`**, phrase **`p50=226 µs / p95=288 µs`**, prefix **`p50=283 µs / p95=367 µs`**, amount pre-normalized (`$10,000`→`[10,45,53]`, `10,000.50`→`[22,67]`, `$5,000`→`[31,88]`), regex `INV-` **`p50=338 µs / p95=458 µs`** (vs `1,873 µs` full scan), regex currency **`p50=709 µs / p95=1,012 µs`** (vs `1,311 µs` full scan), no-match **`p50=133 µs`**.
* [x] Task 9 step 3: R8 `staging` FTS5 check on Redmi — **PASS** via `Spike4Fts5Benchmark` (minified `requery:3.49.0` `SQLiteOpenHelper` + FTS5 + amount + regex, zero R8/JNI errors; *note: `SessionSearchStore` itself is not wired into `SpikeLabScreen` yet — only covered by `:core:storage` `androidTest` on emulators — re-verify once wired in Tasks 4.2/4.3*).
* [x] Dependency upgrade (`llama.cpp b13718`): Redmi Note 10 Lite `staging` (`Task8Step6Runner`, `Q4_K_M`, repack=OFF) — load **`3,772.6 ms`** (vs `3,928.4 ms` `b13436` report / `3.4 s` plan note), TTFT **`21,019.7 ms`** (vs `22,241.2 ms`), decode **`7.84 tok/s`** (`99` tok, vs `7.95 tok/s`, `-1.4%`), peak `VmHWM` **`1,153.8 MiB`** (vs `1,211.5 MiB`, `-57.7 MiB`), missing-model/`freeContext`/`unload` **PASS**.
* [x] Dependency upgrade (`LiteRT 2.5.0`): Redmi Note 10 Lite `staging` (US Passport preset, `<= 240 KB`) — all 4 regression photos **PASS** (`12 MP` `IMG_20240325_190947461.MP.jpg`: **`1,515 ms` cold / `1,187 ms` warm** vs `1,154 / 1,102 ms` on `1.4.2`, `seg=797/492 ms`, `bg=495/492 ms`, `58.2 KB`; `Large size.jpg` `14.88 MP`: **`914 ms`**, `75.7 KB`; `SimpleStraight.jpg`: **`394 ms`**, `51.2 KB`; `WithSpecsSideAngle.jpg`: **`434 ms`**, `70.8 KB`). Exports saved to `/home/prem/Pictures/dailytool_spike3_compare/litert_2_5_0_exports/` (3/4 SHA-256 identical to `1.4.2`; `IMG_20240325` `+1` B diff).
* [x] Phase 2 Spike A: ML Kit OCR on Redmi Note 10 Lite `staging` (`Pictures/ocr_test`, zero crashes, zero R8 errors, peak **`VmHWM=222.8 MiB`**, `PSS=183.8 MiB`, `NatHeap=110.3→11.9 MiB` after `close()`): `DocScanner Jan 27, 2026 11-33 AM.jpg` (`1600×3666`) **`586 ms` cold / `379 ms` warm** (dot-matrix misreads incl. `2968.00`→`2988.00`, `166.25`→`168.25`, `Bil|`, `Al1`, `0f`, column-wise order); `IMG_55bb4981` (`768×1024`) **`129 ms` cold / `127 ms` warm** (`l.Ghee`, `l80`, `ftem`, `&` dropped, header garbled); `IMG_70b09dbb` (`768×1024`, rotated 90°, no EXIF) **`183 ms` cold / `139 ms` warm** (detected bottom-to-top; **`₹` misread into digits/letters** e.g. `₹149.52`→`7149.52`, `₹1144`→`31144`, `₹116`→`3116`, handwritten signature/`EMP ID - 10093505` missed). 5 caught `W xy1` (`ACCESS_NETWORK_STATE`) warnings, no network access.
* [x] Phase 2 Task 3.4 (Redmi `staging`, US Passport preset `<= 240 KB`, exports in `Pictures/spike3_task34/` & local `/home/prem/Pictures/dailytool_spike3_compare/task34_exports/`, zero crashes/R8 errors): `IMG_20240325_190947461.MP.jpg` (`3000×4000`, 12.00 MP) **`1,302 ms` cold / `1,205 ms` warm** (`seg=558/484ms`, `bg=496/506ms`, `crop=18/16ms`, `44.8 KB @ Q=95`, `head=60%`, `padded=true`, `scale=0.33x`, `luma=81, lapVar=176`, **`WARN NOT_FRONTAL [approx] 25%`**; previously cut-off top of hair now full); `Large size.jpg` (`3149×4724`, 14.88 MP) **`926 ms`** (`crop=5ms`, `62.8 KB @ Q=95`, `head=60%`, `padded=true`, `scale=0.20x`, `luma=155, lapVar=1396`, 0 warnings; previously cut-off top of head now full); `SimpleStraight.jpg` (`640×427`) **`416 ms`** (`crop=4ms`, `47.5 KB @ Q=95`, `head=60%`, `padded=true`, `scale=1.34x`, `luma=115, lapVar=128`, 0 warnings); `WithSpecsSideAngle.jpg` (`640×960`) **`437 ms`** (`crop=4ms`, `55.3 KB @ Q=95`, `head=60%`, `padded=true`, `scale=0.75x`, `specksRemoved=7`, `luma=119, lapVar=831`, **`WARN NOT_FRONTAL [approx] 21%`**). **Merged into `master` (`261033e`) & tagged `phase2-task3-4-done`.**
* [~] Phase 2 Task 3.5 (Redmi `staging`, 4 photos × 3 colors [maroon `#800000`, navy `#000080`, red `#FF0000`], zero crashes/R8 errors):
  * *v1 (`Pictures/spike3_task35/`):* baseline `VmHWM=116.4 / PSS=72.0 MiB`, peak **`VmHWM=371.4 MiB / PSS=313.4 MiB`**; recolor `23–78 ms` (`SimpleStraight`), `63–93 ms` (`WithSpecsSideAngle`), `2,833–3,133 ms` (`Large size`), `1,529–1,878 ms` (`IMG_20240325`). Command tab `"paint my shirt red"` end-to-end verified on `WithSpecsSideAngle.jpg` (`495 ms`, warning banner + Before/After preview).
  * *v2 / Task 3.5b (`Pictures/spike3_task35b/` & local `/home/prem/Pictures/dailytool_spike3_compare/task35b_exports/`, mean-anchored additive Oklab shift `new_L = L + 0.80 * (target_L - mean_garment_L)`, masks/edges untouched):* baseline `VmHWM=116.2 / PSS=69.3 MiB`, peak **`VmHWM=372.6 MiB / PSS=313.8 MiB`**; `SimpleStraight.jpg` (`640×427`, recolor **`36–92 ms`**, total `457–513 ms`); `WithSpecsSideAngle.jpg` (`640×960`, recolor **`102–133 ms`**, total `477–508 ms`); `Large size.jpg` (`3149×4724`, recolor **`3,364–3,420 ms`**, total `4,027–4,083 ms`); `IMG_20240325_190947461.MP.jpg` (`3000×4000`, recolor **`2,120–2,413 ms`**, total `2,712–3,005 ms`). Visual check: `Large_size_red` (crimson blazer + white shirt), `Large_size_navy` (deep dark navy, not royal blue), `Large_size_maroon` (deep wine maroon, not orange), `SimpleStraight_navy` (deep navy), `WithSpecsSideAngle_maroon` (richer dark maroon-red, not salmon) all improved markedly; honest note: `IMG_20240325_190947461.MP_maroon` still leans warm rust-orange on the bright laptop-screen shirt and `_navy` reads medium-blue on the shirt due to the bright cyan-white shirt captured alongside darker jeans. **Pending user confirmation of exports before merge to `master`.**

* [x] Phase 2 Task 3.3 (Redmi `staging`, 2 real photos × 3 cases [blemish, scratch, watermark], exports in `Pictures/spike3_task33/` & local `/home/prem/Pictures/dailytool_spike3_compare/task33_exports/`, zero crashes/R8 errors, baseline `VmHWM=112.7 / PSS=68.4 MiB`, **peak `VmHWM=236.5 MiB / PSS=196.4 MiB`**): `IMG_20240325_190947461.MP.jpg` (`3000×4000`, `decode=130ms`): blemish `36×36` (`roi=108×108, r=4.3, inpaint=1ms, total=194ms`), scratch `180×16` (`roi=512×64, r=3.0, inpaint=3ms, total=205ms`), watermark `480×140` (`roi=512×420, r=12.0, inpaint=437ms, total=659ms, warn=[LARGE_AREA]`); `Large size.jpg` (`3149×4724`, `decode=220ms`): blemish `32×32` (`roi=96×96, r=3.8, inpaint=1ms, total=260ms`), scratch `180×16` (`roi=512×64, r=3.0, inpaint=2ms, total=261ms`), watermark `520×140` (`roi=512×420, r=12.0, inpaint=467ms, total=732ms, warn=[LARGE_AREA,ROI_TRUNCATED]`). **Command tab `"remove the pimple at 1420, 1280, 1456, 1316"` end-to-end verified on `Large size.jpg` (14.88 MP): `DISPATCH: skill_inpaint_blemish` → `Inpaint TELEA: box=36x36 roi=108x108 r=4.3 mask=904px in 337ms`.** **Merged into `master` (`02dfe2d`) & tagged `phase2-task3-3-done`.**

* [x] Phase 2 Task 4.1 (hardened & merged into `master`, tagged `phase2-task4-1-done`; `DocumentPage.kind = PAGE | SECTION`, stable 1-based global `DocumentParagraph` index across PDF/DOCX + `DocumentParagraphIndex` + `SessionSearchStore.getParagraph/getPageKind`, OOXML fixes for `mc:AlternateContent` dedupe, nested `<w:p>` stack for `w:txbxContent`, `w:fldChar` complex field stack, `w:sym` glyphs, `ListBullet`/`ListNumber`/`ListParagraph` styles, `w:softHyphen`/`w:noBreakHyphen`, merged cells/nested tables/split runs/`xml:space="preserve"`): Redmi `staging` R8 results — `task41_35page_sample.docx` (`7,435` B / `152,197` B uncomp / `109,611` chars / `71` sections): `380 ms`, `deletedLeaks=0`, `tracked=true`, `pss 71.2->77.5 MiB`, `hwm 115.6 MiB`; **`sample-simple.docx`** (`38,142` B / `18` entries / `833,246` B uncomp): `sections=1, paras=22, chars=1,028, time=52 ms, pss 74.0->74.4 MiB`, **157/157 words (0 missing, 0 extra)**; **`sample-long.docx`** (`165,492` B / `35` entries incl. 18 PNGs / `1,058,392` B uncomp): `sections=18, paras=92, chars=32,508, time=439 ms, pss 74.4->75.9 MiB`, **5,031/5,031 words (0 missing, 0 extra)**; edge cases clean (`empty`, `corrupted`, `encrypted_marker`, `legacy_fake.doc`). Note: `ListNumber` currently renders with `- ` bullets instead of `1./2./3.`.

* [x] Phase 2 Task 4.2 (merged into `master` `faaecfe`, tagged `phase2-task4-2-done`; `DocumentIngestor` + `TextDocumentExtractor` [BOM/UTF-8/UTF-16/Windows-1252, 20 MiB cap, CRLF normalization] + `SearchDocumentSkillExecutor` bound in Command tab, `29/29` `:engine:document` unit tests, instrumented `100p` DOCX PASS on API 36 16 KB emulator & `100p` PDF+DOCX PASS on Redmi `arm64-v8a`, release APK **`42,063,802` B / `40.12 MiB`** delta `+0` B, `Task42IngestRunner` absent from `release/mapping.txt`, air-gap/allowBackup/16 KB PASS): Redmi `staging` R8 end-to-end — **`pdf_test.pdf`** (`100 pages, paras=387, chars=123,184, ingest=463 ms, db=581,632 B, needsOcr=[1, 6], pss=71.5->96.9 MiB, hwm=114.6->136.3 MiB`); **`sample-simple.docx`** (`1 section, paras=22, chars=1,028, ingest=44 ms, pss=96.9->97.3 MiB`); **`sample-long.docx`** (`18 sections, paras=92, chars=32,508, ingest=58 ms, pss=97.3->98.3 MiB, hwm=136.5->142.1 MiB`); search via `SkillDispatcher` (`exact 'the'` `99 hits / 7 ms`, `exact 'Notebook'` `1 hit / 0 ms`, `exact 'Chapter 10'` `1 hit / 0 ms`, `regex 'Chapter\\s+1\\d'` `9 hits / 2 ms`; `summarize`/`smart_patch` return `"not available yet"`); **cancel at 35/100 leaves zero partial rows** (`pagesBefore=119 pagesAfter=119, leftoverP1=false, leftoverP20=false, leftoverPara=false`).

* [x] Phase 2 Task 4.3 (merged into `master` `e1e1885`, tagged `phase2-task4-3-done`; bundled ML Kit Latin `16.0.1` via `PdfRendererOcrBridge` [single reused bitmap ~300 DPI / 3,000 px cap, white fill, EXIF + 0/90/180/270 retry] + `OcrTextLayout` [row-wise overlap clustering, ` | ` cell sep, 2-col gutter] + `OcrNumberCleanup` [whitespace-only, `INR/Rs` currency exclusion for false-positive reduction, `OCR_APPROXIMATE`, `AMOUNT_UNCERTAIN` on leading `7/R/F/3`] + `TextProvenance.OCR` / `isOcrDerived` / `PatchEligibility.RefusedOcrOnly` type guard + `OCR_VERIFICATION_NOTICE` on search hits + Command tab wiring; `40/40` `:engine:document` unit tests passing, `assembleStaging` & `assembleRelease` PASS, release APK **`42,063,802` B / `40.12 MiB`** delta `+0` B, `Task43OcrRunner` absent from `release/mapping.txt`, manifest exception & R8 `ComponentRegistrar` rule verified intact, air-gap/allowBackup/16 KB PASS):
  * **Redmi Note 10 Lite (`staging` R8, zero crashes, note: `airplane_mode_on` read `0` / Wi-Fi connected — app still had zero network access via manifest removal; `com.google.android.datatransport.events` verified `events=0, transport_contexts=0`, only `W l62 ACCESS_NETWORK_STATE` denied warnings; `ocr_test2` folder absent):**
    * `DocScanner Jan 27, 2026 11-33 AM.jpg`: `580 ms | rot=0 (no retry) | cols=1 | chars=1,327 | lines=48 | conf=0.80 | uncertainAmt=true` (`6→8` on `2968.00→2988.00` & `166.25→168.25`; `Bil|`, `Al1`, `0f`, accents `Dísc%`, merged row 1+2, false-positive `AMOUNT_UNCERTAIN` on standalone `350.00`).
    * `IMG_55bb4981-de8e-47cd-bfb2-d404732df410.jpg`: `153 ms | rot=0 (no retry) | cols=1 | chars=412 | lines=21 | conf=0.74 | uncertainAmt=false` (header garbled `POweraa oy TMbi74.3`, `ftem`, `l.Ghee`, `l80`, clean table rows).
    * `IMG_70b09dbb-dcb4-4426-9289-aca12d5745b5.jpg` (sideways 90°, no EXIF): `186 ms | rot=0 (no retry — conf=0.75 kept 0°) | cols=1 | chars=602 | lines=4 | conf=0.75 | uncertainAmt=true` (`₹` misread as `7/R/F/3/*`, sideways box coords collapsed rows into 4 long lines).
    * **Scanned-style PDF (`4,990,193` B, 3p built from the 3 photos):** `pages=3 | ocrPages=[1, 2, 3] | paras=3 | chars=2,343 | total=1,435 ms (avg 478 ms/p) | progress=[OCR page 1 of 3, OCR page 2 of 3, OCR page 3 of 3] | patchGuard(p1): isOcr=true, eligibility=RefusedOcrOnly(g51) | mem: PSS 74.6→218.8 MiB, VmHWM 115.5→256.6 MiB`.
    * **OCR search via `SkillDispatcher` & Command tab UI:** `word 'Flame'` (`1 hit, 1 ms`), `word 'Total'` (`3 hits, 1 ms`), `amount '290.00'` (`1 hit, 0 ms`), `date '27.01.2026'` (`1 hit, 0 ms`), `spaced-source 'logicsoft.co.in'` (`1 hit, 0 ms`) — every hit carries `containsOcr=true` and `notice='OCR text, verify important numbers'`. Command tab `"search for 290.00"` on `scanned_ocr_test.pdf` (ingested `1,362 ms`, DB `29,696` B) verified displaying `⚠ OCR text, verify important numbers` + `Page 2 [OCR]`.
  * **OCR known failure modes:** (1) `₹` glyph misread into `7/R/F/3/*` (`₹149.52→7149.52`, `₹1144→31144`, `₹120→R120`, `₹60→F60`) — flagged only, never auto-corrected; (2) Dot-matrix / thermal confusion (`6↔8`, `1↔l`, `0↔O`, `I↔f`, `U↔J`, spurious diacritics/spaces); (3) Sideways photos without EXIF can pass ML Kit's confidence threshold (`0.75`) so `0°` isn't retried and portrait-space line boxes collapse rows together; (4) Standalone 3-digit amounts starting with `3`/`7` (e.g., `350.00` in a table value column) can trigger false-positive `AMOUNT_UNCERTAIN`; (5) Very dense table headers/footers occasionally merge adjacent rows or wrap values onto the following line.

* [x] Phase 2 Task 4.4 (merged into `master`, tagged `phase2-task4-4-done`; "make it work; no tuning"; `DocumentSummarySkill` + `SummarizeDocumentSkillExecutor` bound to `SkillDispatcher` using production `LlmEngine` [`Q4_K_M`, `repack=OFF`, `n_ctx=2048`], token-based chunker `~900` tok/chunk with `< 150`-tok system prompts, 1-chunk direct & multi-chunk map-reduce, page cap `10` with time estimate before loading, progress `chunk i of n` + remaining seconds, cancel with `freeContext()`, typed `ModelState` handling, `OCR_VERIFICATION_NOTICE` propagation, `aiGenerated=true` / `sourceRangeLabel` / `SummaryMode` disclosure label, reflection class-name audit cleared across production `src/main/`, Command tab + Spike C2 wiring; `7/7` `DocumentSummarySkillTest` unit tests PASS, `testDebugUnitTest` + `assembleStaging` + `assembleRelease` PASS, release APK **`42,063,802` B / `40.12 MiB`** delta `+0` B, `Task44SummaryRunner` absent from `release/mapping.txt`):
  * **Redmi Note 10 Lite (`staging` R8, `Task44SummaryRunner` + Command tab UI, zero crashes):**
    * **Model missing (`ModelState.NotInstalled`):** typed `ModelUnavailable` (`"AI model is not installed yet. Download or import Qwen 2.5 1.5B to summarize documents."`), no crash.
    * **30-page cap (pages 1–30 of `pdf_test.pdf`):** typed `ExceedsCap` returned before loading model (`"Document has 30 pages/sections (cap is 10; estimated time ~15 min). Please specify a page range (e.g. pages 1-5) or focus section."`).
    * **1-page direct summary (page 2, incl. lazy load):** `time=16,693 ms (est=31 s) | chunks=1 | mapReduce=false | ocr=false | PSS=96.6→1,158.9 MiB | VmHWM=139.6→1,189.4 MiB`. Output: `"The Metamorphosis is a book by Franz Kafka. It is part of Project Aldus, which makes it available in PDF format for free. The project aims to make classics affordable and portable."`
    * **8-page map-reduce summary (pages 2–9):** `time=193,587 ms (est=208 s) | chunks=3 | mapReduce=true | ocr=false | PSS=1,158.9→1,171.5 MiB | VmHWM=1,189.4→1,214.5 MiB`. Output: `"Project Aldus Editions, a book-making initiative, offers affordable and free PDF books. Infobooks.org, a similar platform, provides translations in multiple languages. The Metamorphosis, a short novel by Franz Kafka, is divided into three chapters: the first describes Gregor Samsa waking up transformed, the second covers about two months, and the third picks up the story more than a month later. The novel explores themes of transformation, physical description, and the protagonist's emotional state as he struggles with his new identity."`
    * **After `freeContext()`:** `contextActive=false`.
    * **Command tab end-to-end (`pdf_test.pdf` ingested 100p / `1,625 ms`, page 1 OCR'd):** `"summarize this document"` routed to `skill_summarize_document` and immediately enforced 100-page cap (`~50 min` estimate); `"summarize pages 1-2"` showed progress (`Summarizing chunk (1 of 1, ~32s remaining)`) + `Cancel Summary`, completed in `17,420 ms` (`est 32 s`, 1 chunk), and displayed `⚠ OCR text, verify important numbers` with 3-bullet summary.
  * **Section 18 backlog unchanged (not implemented here):** `repack` ON vs OFF rule for content tasks, bullet-count compliance (`N` bullets), instant extractive summary without model, UX thresholds for long tasks.

* [x] Phase 2 Task 4.5 (merged into `master`, tagged `phase2-task4-5-done`; "make it work; no tuning"; `SmartPatchSkill` + `WordDiffBuilder` + `PatchSession` [apply order, undo/redo, max 50, session cache persistence] + `DocumentExporter` [Tier 1 TXT + Tier 2 Markdown tables/headings/lists; Tier 3 PDF deferred] + `SmartPatchSkillExecutor` bound in `SkillDispatcher` + Command tab diff/Accept/Copy/Undo/Redo/SAF `CreateDocument` export wiring; `4/4` `SmartPatchSkillTest` & `7/7` `DocumentSummarySkillTest` unit tests PASS, `testDebugUnitTest` + `assembleStaging` + `assembleRelease` PASS, release APK **`42,063,802` B / `40.12 MiB`** delta `+0` B, `Task45PatchRunner` absent from `release/mapping.txt`):
  * **Redmi Note 10 Lite (`staging` R8, `Task45PatchRunner` + Command tab UI, zero crashes):**
    * **`sample-long.docx` (`92` paras, ingest `135 ms`, propose `0 ms`, export `2 ms`):** patched `Section 1, paragraph #2`, exported `sample-long_edited.md` (`32,564` chars, `#` headings intact) & `sample-long_edited.txt` (`32,526` chars); `undoOk=true | redoOk=true | reloadedCount=1`.
    * **`pdf_test.pdf` (`387` paras, ingest `431 ms`, propose `0 ms`, export `9 ms`):** `page=2, target=1` mapped to global `#1` (`resolvedLocal=true`, warning emitted), exported `pdf_test_edited.md` & `pdf_test_edited.txt` (`123,447` chars); missing-paragraph refusal (`#9999`) reported count `387`.
    * **OCR refusal (`DocScanner Jan 27, 2026 11-33 AM.jpg`, OCR `625 ms`):** returned `RefusedOcrOnly` (`copyOnly=true`, `suggestedText` preserved).
    * **Command tab end-to-end (`sample-long.docx`, `18` sections / `92` paras / `96 ms`):** `"replace paragraph 2 with \"UI patched text\""` routed to `skill_create_smart_patch`, rendered word diff + `Accept`/`Copy`, toggled `Undo`/`Redo` cleanly (`1 -> 0 -> 1`), and exported `/sdcard/Download/sample-long_edited.md` (`32,473` B) via SAF `CreateDocument` without touching the original file.

* [x] Phase 2 Task 4.6 (merged into `master` `69d1a87`, tagged `phase2-task4-6-done`; "make it work; no tuning"; Tier 3 PDF export via pure-JVM `PdfLayoutPlanner` [A4 `595×842` pt, margins, headings 1–4 bold, hanging-indent lists, bordered tables w/ wrapped cells & header repeat, line-by-line pagination with zero split lines, multi-page long table-row slicing, Devanagari/Tamil missing-glyph warning `"some characters may not display"`] + Android `PlatformPdfExporter` [`PdfDocument`, `StaticLayout`, system `Typeface.SANS_SERIF`, `Paint.hasGlyph`, one page at a time, page-1 footer `"Edited copy generated from extracted text"`, page numbers `"Page X of Y"`] + Command tab `"Export .pdf"` via SAF `CreateDocument("application/pdf")`; `3/3` `PdfLayoutPlannerTest` unit tests PASS, `testDebugUnitTest` + `assembleStaging` + `assembleRelease` PASS, release APK **`42,063,802` B / `40.12 MiB`** delta `+0` B, `Task46PdfExportRunner` absent from `release/mapping.txt`, 16 KB / air-gap / allowBackup PASS):
  * **Redmi Note 10 Lite (`staging` R8, `Task46PdfExportRunner` + `PdfRenderer` visual check + Command tab UI, zero crashes):**
    * **`sample-long_edited.pdf`:** `7` pages | `69,135` B | `86 ms` | `PSS 80.8→84.1 MiB` | `VmHWM 117.1→118.1 MiB` (`+1.0 MiB`) | `warnings=[]`. Visual check (`p1`, `p2`): crisp bold title/chapter headings, patched line clean, zero split lines across break, page-1 footer note + `Page 1 of 7` / `Page 2 of 7` clean.
    * **`pdf_test_edited.pdf` (100 extracted pages):** `47` pages | `216,897` B | `367 ms` | `PSS 108.2→101.7 MiB` | `VmHWM 143.3→143.3 MiB` (`+0.0 MiB`) | `warnings=[]`. Visual check (`p1`, `p2`, `p47`): clean A4 reflow, patched page-2 line at top, `Page 1 of 47` / `Page 47 of 47` clean.
    * **`synthetic_mixed_edited.pdf` (headings 1–4, wrapped bullet list, shaded bordered table, Devanagari/Tamil probe):** `1` page | `71,520` B | `67 ms` | `warnings=[]`. Visual check (`p1`): H1–H4 stepped bold sizes, hanging bullets, wrapped table cells with borders, and shaped Devanagari/Tamil (`नमस्ते भारत · வணக்கம் தமிழ்நாடு`) rendered crisply with zero bundled font bytes.
    * **Command tab `"Export .pdf"` end-to-end:** patched `sample-long.docx` paragraph #2, tapped `Accept` → `Export .pdf`, SAF `CreateDocument` pre-filled `sample-long_edited.pdf` and saved `/sdcard/Download/sample-long_edited.pdf` (`66,142` B, `%PDF-1.4`) without altering the original.

### Dependency Upgrade Summary (Between Phase 1 and Phase 2)
* Upgraded on branch `chore/deps-upgrade-phase1-to-phase2` with unit tests, `assembleRelease`, air-gap/allowBackup/16 KB checks, and `spike4_api35_ps16k` (API 35, 16 KB page size) debug smoke tests passing after every step:
  * **Gradle + AGP:** `9.6.0` $\rightarrow$ `9.9.4`, AGP `9.5.2` $\rightarrow$ `9.5.3` (release APK: `19,070,946` B, delta `0` B).
  * **Kotlin:** `2.2.10` $\rightarrow$ `2.5.0` (verified `kotlin-stdlib:2.5.0`; release APK: `19,054,966` B, delta `-15,980` B).
  * **Compose + AndroidX:** `compose-bom` `2026.02.01` $\rightarrow$ `2026.12.00`, `core-ktx` `1.19.1` $\rightarrow$ `1.20.0`, `activity-compose` `1.13.0` $\rightarrow$ `1.13.1`, `compileSdk` `37` $\rightarrow$ `37.1` (`targetSdk` remains `37`; `lifecycle-runtime-ktx:2.11.1`, `androidx.test.ext:junit:1.3.0`, `espresso-core:3.7.0` already latest stable; release APK: `19,067,135` B, delta `+12,169` B).
  * **LiteRT:** `1.4.2` $\rightarrow$ `2.5.0`. Merged manifest stays free of `INTERNET` and adds zero permissions/services/providers/receivers with zero workarounds (adds only `<uses-feature android.hardware.npu android:required="false" />` and 29 optional `<uses-native-library android:required="false" />` tags). All 6 `arm64-v8a` `.so` libs (`libLiteRt.so`, `liblitert_jni.so`, `libai-chat.so`, `libandroidx.graphics.path.so`, `libomp.so`, `libsqlite3x.so`) verified `0x4000`-aligned. Release APK: `21,033,082` B (delta **`+1,965,947` B / `+1.87 MiB`** vs Step c). Real `selfie_multiclass_256x256.tflite` inference verified on `spike4_api35_ps16k` (`init=68ms`, `load=0ms`, `mmap=true`, `seg=603ms`, `TOTAL=1089ms`).
  * **llama.cpp:** `b13436` (`7b6f97fc`) $\rightarrow$ `b13718` (`5595b906d`, latest rolling release tag; note GitHub `/releases/latest` `v1.2.0` is 68 commits *behind* `b13436`). Release APK: `21,131,386` B (delta `+98,304` B vs Step d; total **`+2,060,440` B / `+1.96 MiB`** vs `19,070,946` B baseline). Staging benchmark added to Pending Device Checks above.
  * **Deferred/unchanged note:** `play-asset-delivery(-ktx)` `2.2.2` has stable `2.3.0` available (outside this upgrade scope).
* **LiteRT mask upscale experiment (4 local Spike 3 regression photos on `spike4_api35_ps16k`, LiteRT 2.5.0):**
  * Compared current **Method A** (alpha ramp `0.15..0.85` at mask res, Skia bilinear upscale in `replaceBackground`) vs **Method B** (bilinear upscale raw background probability to source res, then apply alpha ramp).
  * `IMG_20240325_190947461.MP.jpg` (seated man, `3000x4000`): `msA=267` vs `msB=1071`, `iou128=0.99875`, mask `mae=0.279`, RGB `MAE=0.205`.
  * `Large size.jpg` (`3149x4724`): `msA=84` vs `msB=1014`, `iou128=0.99539`, mask `mae=0.781`, RGB `MAE=0.116`.
  * `SimpleStraight.jpg` (`640x427`): `msA=1` vs `msB=18`, `iou128=0.99381`, mask `mae=0.904`, RGB `MAE=0.203`.
  * `WithSpecsSideAngle.jpg` (`640x960`): `msA=4` vs `msB=41`, `iou128=0.99361`, mask `mae=0.833`, RGB `MAE=0.220`.
  * **Decision:** Keep Method A. Upscaling probabilities before the alpha ramp is **4×–12× slower** on 12–15 MP images with nearly identical masks and does **not** resolve the seated-man jeans patchiness (inherent to `selfie_multiclass_256x256.tflite`; present identically in MediaPipe's raw background map).

### Phase 2: Studio Tools & Pipelines (Weeks 6–8) — Execution Order (Riskiest Unknowns First)
1. **a) Verification spikes** *(one at a time, each with its own air-gap, 16 KB, and R8 check)*:
   * [x] Minimal OpenCV build (`4.14.0` `core`/`imgproc`/`photo` static → `libdailytool_inpaint.so`) — **ADOPT** (`0.90 MiB` `.so`, raw APK `+0.91 MiB`, Play DL `+0.34 MiB`, empty manifest diff, `PT_LOAD` `0x4000` / `GNU_RELRO` `0x0ec000`, R8 keep rule in `engine/image/consumer-rules.pro`, Redmi `staging` `64/256/512` `2–12 ms`; see Section 14.1).
   * [x] ML Kit bundled OCR (`com.google.mlkit:text-recognition:16.0.1`) — **ADOPT WITH EXCEPTION** (`tools:node="remove"` for `INTERNET` & `ACCESS_NETWORK_STATE` only + `ComponentRegistrar { public <init>(); }` R8 keep rule; raw APK `+12.59 MiB`, Play DL `+5.50 MiB`, 16 KB `0x4000` verified, offline runtime verified on API 35 16 KB & API 28; see Section 14.1).
   * [x] PDFBox-Android (`2.0.27.0`) on a large PDF — **REJECTED (History)** (`1.64 s` / 100p, `+5.52 MiB` Play DL, `140.9 MiB VmHWM`; reverted `9f8d019` because last release is `2023-01` and PDF parsers handle untrusted input).
   * [x] PDFium (`bblanchon/pdfium-binaries` `chromium/8230` / `162.0.8230.0`, non-V8 / non-XFA) — **ADOPT** (`2026-12-23`, SHA-256 verified, exact `0x4000` `PT_LOAD` & `GNU_RELRO`, empty manifest diff, Play DL **`+3.25 MiB`**, raw APK **`40.12 MiB` / `9.88 MiB` headroom**, Redmi `staging` **`615 ms`** / 100p, `peakPSS 99.2 MiB`, `VmHWM 139.7 MiB`, `14/14` quality checks, `encrypted` & `corrupted` clean, `SdkExtensions.S=3`, `getTextContents()=false`; see Section 14.1).
2. **b) Image engine (`:engine:image`):**
   * [x] Head-aware crop and passport quality (Task 3.4) — merged into `master` (`261033e`), tagged `phase2-task3-4-done` (`HeadAwareCropper`, `PassportPhotoSkill`, `PassportPresetTable.headHeightRange`, Redmi `staging` 4-photo regression verified in `Pictures/spike3_task34`, release/air-gap/allowBackup/16 KB PASS).
   * [x] Garment recolor (Task 3.5) — merged into `master` (`fe64466`), tagged `phase2-task3-5-done` (`GarmentRecolorEngine`, `GarmentRecolorSkill`, Redmi `staging` 4×3 batch + Command tab `"paint my shirt red"` end-to-end verified, release/air-gap/allowBackup/16 KB PASS).
   * [x] OpenCV inpainting (Task 3.3) — merged into `master` (`02dfe2d`), tagged `phase2-task3-3-done` (ROI-only TELEA, Redmi `staging` 2×3 batch exported to `Pictures/spike3_task33`, `1–3 ms` blemish/scratch, `437–467 ms` watermark, peak `VmHWM=236.5 MiB / PSS=196.4 MiB`, Command tab `"remove the pimple at 1420, 1280, 1456, 1316"` verified at `337 ms` on 14.88 MP, release/air-gap/allowBackup/16 KB PASS).
3. **c) Document engine (`:engine:document`):**
   * [x] DOCX extractor (Task 4.1) — hardened & merged into `master`, tagged `phase2-task4-1-done` (`PageKind.PAGE|SECTION`, global 1-based `DocumentParagraph` index, full OOXML construct coverage, real `sample-simple.docx` 157/157 & `sample-long.docx` 5,031/5,031 words verified on Redmi `staging` R8).
   * [x] Document ingestion pipeline (Task 4.2) — merged into `master` (`faaecfe`), tagged `phase2-task4-2-done` (`DocumentIngestor`, `TextDocumentExtractor`, `SearchDocumentSkillExecutor` wired in Command tab, unit + emulator + Redmi `arm64-v8a` instrumented tests PASS, Redmi `staging` R8 `pdf_test.pdf` `463 ms`, `sample-long.docx` `58 ms`, search `0–7 ms`, cancel leaves zero partial index).
   * [x] OCR bridge (Task 4.3) — merged into `master` (`e1e1885`), tagged `phase2-task4-3-done` (`PdfRendererOcrBridge`, `OcrTextLayout`, `OcrNumberCleanup`, `OcrRotationStrategy`, `MlKitOcrRecognizer`, `TextProvenance.OCR` + `PatchEligibility.RefusedOcrOnly`, Command tab search + notice verified, `datatransport` DB `0` rows, scanned 3p PDF `1,435 ms / 478 ms/p`, peak `PSS 218.8 / VmHWM 256.6 MiB`).
   * [x] Summarization benchmark gate then skill (Task 4.4) — merged into `master`, tagged `phase2-task4-4-done` (`DocumentSummarySkill`, `SummarizeDocumentSkillExecutor`, `~900`-tok chunker, map-reduce, 10p cap w/ estimate, cancel + `freeContext()`, typed `ModelState`, `aiGenerated`/`sourceRangeLabel`/`SummaryMode`, OCR notice, reflection class-name audit clean; Redmi `staging` R8: 1p `16.7 s` / 8p 3-chunk `193.6 s` / 30p & 100p caps, peak `VmHWM 1,214.5 MiB`, Command tab `pages 1-2` OCR notice verified).
   * [x] Smart patch (Task 4.5) — merged into `master`, tagged `phase2-task4-5-done` (`SmartPatchSkill`, `WordDiffBuilder`, `PatchSession` max 50 w/ undo/redo & cache persistence, `DocumentExporter` TXT/Markdown, `SmartPatchSkillExecutor`, Command tab diff/Accept/Copy/Undo/Redo/SAF export; Redmi `staging` R8: `sample-long.docx` `propose=0 ms / export=2 ms`, `pdf_test.pdf` page-local→global `propose=0 ms / export=9 ms`, OCR `RefusedOcrOnly` copy-only verified, `/sdcard/Download/sample-long_edited.md` exported cleanly).
   * [x] PDF export (Task 4.6) — merged into `master` (`69d1a87`), tagged `phase2-task4-6-done` (`PdfLayoutPlanner`, `PlatformPdfExporter`, `PdfDocument` + `StaticLayout`, system sans, Devanagari/Tamil glyph check, Command tab `"Export .pdf"` via SAF; Redmi `staging` R8: `sample-long_edited.pdf` `7p / 86 ms`, `pdf_test_edited.pdf` `47p / 367 ms / +0.0 MiB HWM`, synthetic H1–H4/list/table/Devanagari/Tamil visually verified, `/sdcard/Download/sample-long_edited.pdf` saved cleanly).
4. **d) Integration:**
   * [x] Wire executors for every skill into `SkillDispatcher` (with `SkillExecutionResult` error handling) — all 8 action skills bound via unified `createSkillDispatcher(...)` (`master` `72a73d5`; removed old split factories); typed `SkillNotice` (`OcrVerify`, `AiGeneratedSummary(range)`, `EditedCopy`, `LargeArea`, `OcrCopyOnly`) lifted into `SkillDispatchOutput.notices` via `SkillDispatchMetadata`, separate from `warnings`; `ResizeCompressSkillExecutor` warns on missed KB budget; `RemoveBackgroundSkillExecutor` warns `"image backgrounds are not supported; used solid color"` when `replacementImageId` is set; real image-background replacement logged in Section 18.

### Pending Device Checks (Carry-Forward to Phase 3/4)
* [ ] Run `RegressionPhotosInstrumentedTest` on a connected device with `spike3_originals/` pushed (4 regression photos through passport, resize/compress, and garment recolor; checks dimensions, KB budget, and input SHA-256 immutability).
* [ ] Manual Airplane Mode ON privacy demo (`airplane_mode_on=1`) before launch.
* [ ] **Launch checklist — Play AI-Generated Content policy (in-app report/flag):** Confirm with Google Play policy review whether the local *"Report this reply"* dialog (reason: offensive / inaccurate / other, optional note, Copy report + optional user-initiated Send by email, nothing stored remotely) satisfies the in-app flagging requirement for an offline/no-internet app.
* [ ] **Launch checklist — Model-needed-for-chat onboarding:** Verify first-run UX clearly explains that general chat and summarization require the offline AI model (`ModelSetupCard` / Setup screen) while photo edits and document search work immediately.
* [ ] **Launch checklist — Privacy statement ("chat is not stored"):** Include *"Chat is not stored"* (session-only in RAM; cleared on *New chat* or app close; zero disk writes, zero prompt/reply logging, no internet permission) in the in-app Privacy section, Play Store listing, and Data Safety form.
* [ ] Verify Devanagari/Tamil PDF font rendering and missing-glyph fallback warning on a second Android device (different OEM font set).
* [ ] Optional real-world PDF samples: invoice with multi-column table, scanned-page PDF, fillable/acroform PDF.
* [ ] Phase 4: Release build 16 KB runtime check on a 16 KB-page device/emulator and Memory Profiler peak RAM ≤ `1.7 GB`.

### Phase 3: Adaptive UI & Session Management (Weeks 9–11)
* **Phase 3A Foundation — Chat-first Revision (`master`, tagged `phase3a-done`):**
  * [x] **`:core:designsystem`:** Material 3 theme (light/dark, optional dynamic color default off, typography, shapes, spacing tokens, semantic warning/notice/privacy colors, `WindowCompat` system-bar icon contrast sync), 7 shared components (`PrivacyBadge` with full + compact `"Offline"` variants, `ActionChipRow`, `ResultCardShell`, `WarningBanner`, `NoticeBanner`, `ProgressCard`, `EmptyState`) with English string resources & light/dark `@Preview`s, and debug/staging-only `ComponentGalleryScreen` (`src/debug/`).
  * [x] **`:feature:studio`:** Headless MVI `StudioViewModel` (`StudioPhase`: `NoFile`, `Staging`, `Ready`, `Processing`, `HasResult`, `Error`; MIME/extension auto-detection `resolveSessionFileKind`; command-first `AttachRequiredCard` + auto-run on attach; live-updating in-chat `ModelSetupCard`; single-file replacement `"Start a new chat?"` guard; user bubble attachment metadata; dedicated orchestration `Mutex` separate from engine `sharedInferenceMutex`; `SessionCacheManager`, `DocumentIngestor`, `SkillPreRouter`, `createSkillDispatcher`, `ModelRepository`, `PatchSession`, and `DocumentExporter`/`PlatformPdfExporter` ports & Android adapters; process-death restore; password PDF prompt; large-area fill confirmation). All **11/11** headless `StudioViewModelTest` unit tests PASS.
  * [x] **Chat-first App shell (replaced `HomeScreen`, deleted):** Single `MainActivity` (`singleTop`, `enableEdgeToEdge()`, `android:enableOnBackInvokedCallback="true"`) opening directly on `ChatScreen` (compact `"Offline"` `PrivacyBadge` in top bar, overflow menu with `New chat` / `Settings` + debug-only Spike Lab / Component gallery / theme toggle, empty state with 5 example chips, composer with `+` SAF picker / attachment preview chip / send, `LazyColumn` timeline with generic result cards and progress card with Cancel). `Settings` placeholder lists AI model (opens Setup placeholder), Privacy, and Open-source licenses. External `ACTION_SEND` and `content://` `ACTION_VIEW` intent filters preload shared images, PDF, DOCX, TXT, and MD files with zero new permissions.
  * [x] **Checks:** Release APK **`43,549,874` B (`41.53 MiB`, under `50 MiB` budget)**; staging APK `61,785,440` B (`58.92 MiB`); release `mapping.txt` has **`0`** matches for Spike Lab / Component Gallery / `DebugOverlay` / `HomeScreen` (`11,008` in staging); merged release manifest permissions unchanged (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; `INTERNET` absent, `allowBackup=false`); `verifyRelease16KbAlignment` / `Staging` (10/10 `.so` `0x4000`) PASS; unit tests across `:domain:skills`, `:feature:studio`, `:core:storage`, `:core:modeldelivery`, `:engine:image`, `:engine:document`, and `:app` PASS.
  * [x] **Redmi R8 staging check (`Redmi Note 10 Lite`, Android 13, `cb4380a0`):**
    * Empty state renders cleanly with `"Offline"` badge and 5 example chips; tapping a chip fills composer; sending without attachment shows `AttachRequiredCard` + **Attach file** button.
    * Real-device bug caught & fixed: `StudioViewModel` had been passed `sharedInferenceMutex` (locked internally by `LiteRtImageSegmenter` / `LlamaCppEngine`), causing a non-reentrant `Mutex` deadlock. Split out `studioOperationMutex` in `MainActivity`.
    * Re-verified live after fix: attached `output_edited.jpg` (`159 KB`), sent `"make a US visa photo"` → completed in **`792 ms`** showing generic `Photo result` card with amber warning (`"No face found; fell back to centered crop."`); light ↔ dark mode renders cleanly with crisp white status icons; shared photo from Google Photos via `ACTION_SEND` preloaded cleanly (`"Photo attached: Large size.jpg. What would you like to do?"`, `1.3 MB` preview chip); zero crashes (`mobile_list_crashes` = `[]`).
  * [x] **Phase 3A UI polish (merged as `phase3a-done`):** `Icons.AutoMirrored.Filled.ArrowBack` with content description on Settings, Setup, and Component gallery; sun/moon theme toggle button in Chat top bar persisted in app-private `SharedPreferences` (`ThemeMode`: `SYSTEM` default / `LIGHT` / `DARK`); Settings segmented Theme selector; debug-only theme toggle removed from overflow menu so release overflow has only `New chat` and `Settings`. Verified on Redmi R8 staging (`app-staging.apk`, dark/light + persistence across relaunch, zero crashes).
* **Phase 3B — General Offline Chat (`feat/phase3b-chat`, awaiting user confirmation before merge):**
  * [x] **`LlmChatSession` & native KV/template/sampling:** Uses embedded GGUF chat template (`common_chat_templates_init`), sampling `temp=0.7`, `top_p=0.9`, `top_k=40`, `repeat_penalty=1.1`, `n_ctx=2048`, max `400` tokens with `Continue` when truncated. System prompt (`<150` tokens) includes device date/time, offline/no-live-info/may-be-wrong/language/no-file-edits rules. Preserves KV cache across turns; tracks turn spans and evicts oldest complete turn(s) via `llama_memory_seq_rm` + `llama_memory_seq_add` (falling back to *"This chat is getting long - start a new one"* if shift is unavailable).
  * [x] **Deterministic routing (model never chooses tools):** Matched skill -> unchanged; `Unsupported(web_or_live_info)` -> fixed offline message without calling the model; no-match with no file -> chat; no-match with file + question (`?`, `what/why/how/who/explain/tell me`, `kya/kaise/kyun/batao`, Devanagari equivalents) -> chat; no-match with file + vague -> file chips plus **`Ask AI`** chip. Chat never runs a skill.
  * [x] **UI, Memory, Privacy & Report:** Streaming plain-text bubble (auto-scroll when near bottom), `Stop` button while generating, `Copy`, *"AI can make mistakes"* note, *"Loading AI model - the first reply takes a few seconds"*, `ModelSetupCard` when model missing, `Retry` on errors, `Continue` when truncated. Lazy load on first chat message, kept loaded while active in foreground, unloaded after 5 min in background, `prepareForHighResImage` called before image skills. All prompt/reply/token-text logs removed from `ai_chat.cpp`; `New chat` resets KV cache and history; zero disk persistence. *"Report this reply"* dialog (Offensive / Inaccurate / Other + note, Copy report + optional `mailto:` Send by email, nothing stored remotely).
  * [x] **Unit tests & checks:** `:engine:llm:testDebugUnitTest`, `:domain:skills:testDebugUnitTest`, `:feature:studio:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:compileReleaseKotlin`, `:app:assembleStaging` (R8), `verifyStagingNoInternetPermission`, `verifyStagingNoAllowBackup`, and `verifyStaging16KbAlignment` all PASS.
  * [x] **Redmi Note 10 Lite (`cb4380a0`) R8 staging results:**
    * `"what's the weather"` -> fixed offline message, **0** LLM calls.
    * 8-turn chat (KV cache kept, no re-prefill): `turn=1` `prefill=1484ms` `ttft=1654ms` `9.64 tok/s` `ctx=141/2048`; `turn=2` `1033ms` `1157ms` `9.20 tok/s` `173`; `turn=3` `1064ms` `1185ms` `8.91 tok/s` `207`; `turn=4` `1006ms` `1123ms` `9.30 tok/s` `236`; `turn=5` `870ms` `986ms` `9.05 tok/s` `263`; `turn=6` `832ms` `968ms` `7.85 tok/s` `304`; `turn=7` `865ms` `1006ms` `8.11 tok/s` `331`; `turn=8` `1257ms` `1383ms` `8.17 tok/s` `374` (correctly recalled Japan from turn 1!). Peak `VmHWM` **`1,198.4 MiB` (`1,227,148 kB`)**, `RssAnon` `~162–187 MiB`.
    * `New chat` reset KV cache cleanly (`turn=1` back to `ctx=254/2048`); 20-country list stopped mid-stream cleanly (`genTokens=114`, `8.54 tok/s`, `stop=STOPPED`).
    * Privacy log check: **0** prompt/reply content lines in app PID logs.
    * Image/doc regression: `"make a US visa photo"` (no file) -> `AttachRequiredCard`; attaching 12 MP `output_edited.jpg` unloaded LLM (`VmRSS` `1,200 → 285 MiB`) and auto-ran US visa photo in `942 ms`; `sample-simple.docx` vague `"hmm hello"` showed chips + `Ask AI`; `"search for test"` returned `Search results`. Zero crashes.
    * Honest quality/backlog observations (no tuning in 3B): `"What is 17 * 24?"` answered `384` (wrong; expected `408`); `"namaste, chai kaise banate hain?"` answered `"Namaste! The tea is served. How are you today?"` (wrong language & ignored question); `"printing press"` matched `"dress"` (`skill_recolor_garment`) via `TextNormalizer` edit-distance-1 typo tolerance; 20-country list claimed Tokyo is the #2 financial center; Markdown `**` renders literally; minor auto-scroll lag on rapid multi-turn growth.
  * **Chat UX Fix Pass Spec (`feat/phase3b-chat`, in progress):**
    * **Conversation continuity:** The file session is strictly separate from the chat timeline. Attaching a file appends a user message with the attachment and **never** clears the timeline; only *New chat* clears the chat and resets the LLM KV cache. Removing the composer attachment chip before sending simply removes the chip (and unstages the unsent file). After sending, a pinned file bar below the top bar shows the active file with an `×`: removing it clears only the file session (chat and result cards stay; confirm only if there are unsaved edits). Replacing a file asks for confirmation only if there are unsaved edits.
    * **Live progress:** All long tasks (ingestion, OCR, summaries, image skills from stage timings, export) emit real stage labels (e.g. `"Reading page 3 of 12"`, `"Finding the person"`, `"Compressing"`, `"Summarizing part 2 of 3"`) through a throttled `StateFlow` (~10 updates/s, `100 ms` min interval), staying indeterminate (`progress = null`) until a real fraction exists. Fixes the `SessionSearchStore` batch-20 bug that only emitted `100%` for documents with `<= 20` pages.
    * **Attach menu (ChatGPT/Gemini style):** `+` opens a `ModalBottomSheet` with **Photos** (system Photo Picker, images only), **Camera** (system camera intent via `FileProvider`, **zero `CAMERA` permission**; verified in merged manifest), and **Files** (PDF, DOCX, TXT, MD only). External share-to (`ACTION_SEND` / `ACTION_VIEW`) remains intact.
    * **Clarification card:** After tapping a chip, all chips are disabled, the chosen chip is highlighted (`"Answered"`), and double taps are ignored.
    * **Language routing & Tanglish:** Requests like `"answer in Tamil"`, `"reply in Hindi"`, `"explain in Tamil"`, or `"in Tanglish"` route to chat with the reply language set in the system prompt for the rest of the conversation (`"Tanglish"` = Tamil written in English letters). The `translate` unsupported rule applies **only** when a file is attached and the user asks to translate it. Tanglish question/command words (`enna`, `eppadi`, `sollu`, `theriyuma`, `panna`, `vendum`, `irukku`, `seri`, `kudu`, `maathu`, `kammi`) are added to `ChatQuestionDetector` and `SkillRegistry`, and Tamil-script questions route to chat. A one-time note (*"Replies in Tamil from this small offline model may be inaccurate"*) is shown for Tamil/Tanglish turns.
    * **Basic Markdown:** Lightweight custom parser converting assistant reply Markdown (**bold**, *italic*, bullets, numbered lists, `inline code`, fenced code blocks) to Compose `AnnotatedString` / block rendering with zero new libraries and JVM unit tests.
    * **Redmi Note 10 Lite (`cb4380a0`) R8 staging verification (2026-12-30):**
      * **Cold-start background preload:** native lib `10 ms`, model load `3,803 ms`, system prompt prefill (`123` tokens) `7,558 ms`, **total `11,376 ms` (~11.4 s)** (`ok=true`).
      * **Mid-chat rotation:** portrait → landscape (`2400×1080`) → portrait kept the full timeline with no stale screen and **zero model reload**.
      * **Attach menu & merged manifest:** bottom sheet showed **Photos / Camera / Files**; `Files` filtered to PDF/DOCX/TXT/MD only; merged staging manifest gained **zero new permissions** (`CAMERA` and `INTERNET` absent; `FileProvider` registered with `exported=false`, `grantUriPermissions=true`).
      * **Conversation continuity:** `"Hi can you read my doc"` + reply → attached `pdf_test.pdf` (`1.3 MB`, `100` pages) → earlier messages stayed, attachment bubble appended, composer chip shown → sending `"hmm"` moved file to **PinnedFileBar** (`1.3 MB • 100 pages`, `×`) → tapping `×` removed only the file bar while keeping chat and `Search results` card.
      * **Clarification card & scroll-to-bottom:** tapping `"Search text"` showed **`Quick clarification • Answered`**, disabled all chips, highlighted `"Search text"` in teal, and ignored double taps. Scroll-to-bottom FAB appeared when scrolled up and jumped cleanly to the latest message.
      * **10 Tamil/Tanglish prompts (honest quality report):**
        1. `"answer in Tamil"` → triggered one-time accuracy note + switched system prompt; **garbled Tamil + leaked Arabic/English** (`"வணக்கம், பிரதம்... சமثلமிடு... தொழில்நுwares்கள்"`, stopped at `219` tokens).
        2. `"vanakkam, eppadi irukkeenga?"` → note did NOT repeat; **garbled Tamil** (`"வணக்கம்! இதற்கு வழியை அறியுள்ளது... சமثلமிடு..."`).
        3. `"Chennai enna state la irukku?"` → **wrong/garbled Tamil** (`"நான் முழுவது இடாய்ச்சி செலவியப் போனான்கள்..."`).
        4. `"India capital enna?"` → **wrong/garbled Tamil** (`"இந்தியகள் சுலப் போனான்கள்..."`).
        5. `"answer in Tanglish"` → mid-session system prompt switch succeeded (no crash, KV reset to `ctx=160/2048`); replied in English (`"Sure, what would you like me to answer?..."`).
        6. `"tea eppadi poduvathu sollu"` → refused in English (`"I'm sorry, but I am unable to assist with that request."`).
        7. `"explain in Tanglish: what is RAM?"` → **accurate answer**, but in **English** instead of Tanglish.
        8. `"oru nalla quote kudu"` → misread `"quote"` as live price quote and declined.
        9. `"unga per enna?"` → bogus refusal (`"I'm not able to continue the conversation anymore due to technical limitations."`).
        10. `"phone battery save panna tips sollu"` → understood topic and rendered a clean **Markdown numbered list (1–6)** in English (note: tip #6 repeated the lithium-ion full-discharge myth).
      * **Privacy & stability:** `0` prompt/reply content lines in app PID logs; `0` crashes (`mobile_list_crashes` = `[]`).
* **Recommended Execution Order ("When to do what"):**
  1. ~~**3B merge**~~ — merged into `master` (`4fc4baa`, tagged `phase3b-done`).
  2. **3C — Result cards** (implemented on `feat/phase3c-result-cards`; pending user confirmation before merge): rich photo, search, summary, patch proposal, and OCR copy-only cards + chat fixes (Tamil honesty note, reply language in user turn, over-refusal prompt).
  3. **3D — Inspection sheet and dialogs** (expandable Before/After slider, tap/drag blemish box, document diff view, password PDF prompt, oversized summary cap prompt, error recovery sheets).
  4. **3E — Settings, onboarding, and accessibility** (full Model Setup / `ModelPendingScreen`, Settings polish, TalkBack / 48dp / font-scale a11y audit).
  5. **Phase 4 — Hardening, benchmarking, and launch** (16 KB runtime check, peak RAM profiler <= `1.7 GB`, privacy socket audit, Play release checklist).
* [x] **Phase 3C — Result Cards & Chat Fixes (`feat/phase3c-result-cards`, pending merge confirmation):**
  * **Small chat fixes:**
    * Tamil/Tanglish honesty: Tamil/Tanglish/Tamil-script requests keep replies in simple English and show a one-time notice (`"Tamil replies aren't reliable on this offline model yet, so I'll answer in English."`); Hinglish unchanged.
    * Reply language now travels inside each user turn (`[Please reply in <lang>.]\n<text>`) instead of rewriting the system prompt — zero KV reset / zero loss of chat memory mid-conversation.
    * System prompt updated with `"Never refuse harmless requests; if you do not understand, ask the user to rephrase."` Confirmed `"quote"` is not in router live-info keywords.
    * Fixed `TextNormalizer.stem("news") == "new"` bug (`SINGULAR_PRESERVE_WORDS = setOf("news", "lens")`) that caused prompts containing `"new"` (e.g. `replace para 2 with: "New text"`) to match `web_or_live_info`.
    * Fixed `SlotExtractor.extractPageRange` to handle single-page requests (`"summarize page 1"` → `"1-1"`, `"pg #5"` → `"5-5"`), preventing unintended whole-document summaries.
  * **Result cards (stateless composables, light/dark `@Preview`s, one public type per file, state hoisted, strings in resources, 48 dp targets, content descriptions, non-colour-only cues):**
    * `ImageResultCard` + `BeforeAfterImageSlider` (drag handle + tap-to-toggle, dimensions/KB/budget banner, warnings, passport head %, Apply/Save SAF/Share `FileProvider`/Undo, refinement chips, downsampled `Dispatchers.IO` bounded `16 MiB` `LruCache`).
    * `SearchResultCard` + `SearchSnippetHighlighter` (query, hit count, bold+underline matches, page/section label, `"Show more"`, OCR notice, tap-to-copy).
    * `SummaryResultCard` (AI disclosure, Markdown body, Copy, Share, Export, chips).
    * `PatchProposalCard` + `PatchDiffFormatter` (strike-through + underline word diff, Accept/Reject, Undo/Redo, Export menu TXT/MD/PDF, edited-copy notice) and `OcrCopyOnlyCard`.
  * **Redmi Note 10 Lite (`cb4380a0`, R8 staging, PID `32046`) verification:**
    * **Manifest permissions (staging):** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` — no `CAMERA`, no `INTERNET`, no `ACCESS_NETWORK_STATE`.
    * **Memory:** `VmHWM` = **`1,429,084 kB` (~1.40 GiB / 1.43 GB)**, `VmRSS` = **`845,348 kB` (~825.5 MiB)** after chat + language switch + 3 image edits + search + 1-page summary + patch + export.
    * **Timings (logcat):**
      * Cold-start background preload: `9.83 s` (system prompt prefill `135` tok in `6,533 ms`). Post-image-skill reload: `7.98 s` (`6,209 ms` prefill).
      * 1-page summary (`summarize pages 1 to 1`, 2 map chunks + 1 reduce): **`109.9 s`** total (chunk 1: `56.5 s` / `850` prompt + `79` gen tok; chunk 2: `29.0 s` / `340` prompt + `89` gen tok; reduce: `24.3 s` / `197` prompt + `115` gen tok).
      * Image skills (passport, recolor, inpaint) and search/patch completed near-instantly (~`<1–2 s` interactive).
    * **Functional checks passed:** Chat memory across language switch (`"mango"` recalled after `"answer in Tamil"`, zero KV reset); passport (`600×600 px • 61.9 KB`, `Within 240 KB limit`, `Head is 60% of the photo`), tap-to-toggle, Apply (`61 KB`), Undo (`1.4 MB`), Save to Downloads (`1000000863_edited.jpg`, `63.40 kB`), Share (`ACTION_SEND` chooser via `FileProvider`); recolor (`3149×4724 px • 83.1 KB`, clothing warning); inpaint (`480×720 px • 83.5 KB`); search (`"lorem"` → 7 hits, `"Show more"`, clipboard copy verified); 1-page summary (AI disclosure, progress bar `33%` + Cancel, Share chooser); patch (`"New updated text"` strike-through/underline diff, Accept/Undo/Redo, Export dropdown TXT/MD/PDF, SAF save to Downloads); `0` crashes (`[]`); `0` prompt/reply content lines in logcat.
    * **Issues fixed on this branch (verified on Redmi `cb4380a0` R8 staging unless noted):**
      * **Bare `"answer in Tamil"` directive:** `ReplyLanguageDetector.isBareLanguageDirective` + fixed English reply (`"Okay, I'll answer in simple English. What would you like help with?"`) without calling the LLM, with one-time notice. Verified live on Redmi (zero garbled Tamil).
      * **`"summarize page 1"` range bug:** `SlotExtractor.extractPageRange` now parses single-page references (`"page 1"` → `"1-1"`, `"pg #5"` → `"5-5"`). Verified live on Redmi (`Summarizing part 1 of 2 (1 of 3, ~152s remaining)`).
      * **Duplicate cancel message race:** Replaced single shared `cancelFlag` with per-job `AtomicBoolean` (`activeCancelFlag`) in `StudioViewModel` so cancelling a job and immediately starting a new one never resets the old job's flag or emits a stale `"Summarization cancelled."`. Unit-tested (and re-built in staging).
      * **`BeforeAfterImageSlider` edge clip:** Clamped divider line and 48 dp handle X offset inside container bounds; verified live at `1.0f` (`Before`) with zero clipping.
      * **`ImageResultCard` / `PatchProposalCard` polish:** Tightened image card action padding so `Apply`, `Save`, `Share`, and `Undo` fit on one single row; `Undo`/`Redo` now sync card `accepted` state (`• Applied` / `• Accepted` clear on Undo and return on Redo); recolor refinement chips avoid repeating the colour just applied (`Maroon` / `Forest green` after navy blue). All verified live on Redmi.
      * **`SearchResultCard` pluralization & markers:** Added `<plurals name="card_search_match_count">` (`"7 matches for “lorem”"`) and updated `SearchSnippetHighlighter` to strip SQLite FTS `[` `]` delimiters in both display and clipboard copy. Verified live on Redmi.
      * **`SummaryResultCard` chip wrapping & chunk prompt:** Replaced horizontal chip row with wrapping `FlowRow` of `AssistChip`s; added explicit source-range context (`"part X of Y of <range>. Do not invent other page numbers."`) to `DocumentSummarySkill` map/reduce prompts.
      * **Export default filename:** `AndroidStudioSessionPort.getSuggestedSaveName` appends `_copy` when the input stem already ends in `_edited` (`sample-long_edited_copy.pdf` verified live in SAF).
    * **Remaining minor notes (for 3D / model backlog):**
      * Passport `Before`/`After` crops differ in framing/scale so the split line is offset (expected from head-aware 600×600 crop vs. full portrait).
      * Scroll-to-bottom FAB floats over the bottom of cards when not scrolled to the latest message.
      * Small offline model (`Qwen 2.5 1.5B`) still handles multi-chunk 1-page summaries slowly (`~110 s` on CPU).
* [ ] **Phase 3D+ — Inspection Sheet, Modals, Setup & Settings (not started):**
  * [ ] **Screen 1 — `ModelPendingScreen`:** Download progress (`PadModelDeliveryManager`), sample capability cards, SAF `.gguf` import button (`SafModelImporter`); image tools stay usable while `:ai_model_pack` is downloading/missing.
  * [ ] **Screen 2 — Main Studio Workspace:** `PinnedFileHeader` (thumbnail, file kind/stats, action menu, non-destructive save/export), `ChatTimeline` (user prompts, assistant rationale, action chips, `ResultCard`s with 48dp a11y targets & TalkBack labels), progress/cancel bar for `> ~5 s` tasks (summary, OCR, large ingest), and `CommandComposer` (text input + Attach Photo/Document/Camera-OCR).
  * [ ] **Screen 3 — Expandable `StudioInspectionSheet`:** Before/After split comparison slider for images (plus tap/drag blemish box selection and `LARGE_AREA` confirmation prompt), side-by-side/word-diff view for documents (`Accept`, `Copy`, `Undo`, `Redo`, `Export .md / .txt / .pdf` via SAF), and explicit labels (`OCR text, verify important numbers`, `AI-generated summary of <range>, verify important facts`, edited-copy notice).
  * [ ] **Screen 4 — Modals / Prompts:** Password-protected PDF prompt, oversized summary cap prompt (showing time estimate + range/section picker), and model-missing/error recovery sheet.

### Phase 4: Hardening, Benchmarking & Launch (Weeks 12–14)
* [ ] Profile memory with Android Studio Profiler (verify peak RAM $\le 1.7$ GB).
* [ ] **16 KB page-size runtime verification (before first Play upload):** Run the release build on a real 16 KB-page device or emulator (`PT_LOAD` ELF check in `Verify16KbAlignmentTask` is necessary but not sufficient — a misaligned RELRO segment crashes at runtime). Google Play 16 KB enforcement date: **February 1, 2027**.
* [ ] Strict privacy audit: verify zero network sockets via OS packet inspection.
* [x] **Dependency-upgrade task (Kotlin 2.5.0 / LiteRT 2.5.0 / llama.cpp `b13718` & segmentation mask follow-up):** Completed between Phase 1 and Phase 2 (see Dependency Upgrade Summary above). LiteRT `2.5.0` passed manifest/16 KB/APK checks (`+1.87 MiB`); mask probability-upscale-before-ramp experiment confirmed no fix for seated-man jeans patchiness and 4×–12× higher cost, so Method A was kept.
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
| **Transitive Google Telemetry / `INTERNET` Dependencies** | High | Google AARs (`mediapipe:tasks-core` via `datatransport`, and potentially bundled ML Kit dependencies) can pull `android.permission.INTERNET` and telemetry services into the merged manifest. Mitigate by using plain LiteRT (`2.5.0`, zero telemetry/network permissions), auditing any future AAR manifest merges (e.g., ML Kit), and enforcing `VerifyNoInternetPermissionTask` on every release build. |
| **LiteRT Low-Contrast Segmentation Mask Patchiness** | Low–Medium | On the seated-man photo (light jeans on light background), `selfie_multiclass_256x256.tflite` is patchy in the jeans area on both LiteRT (`1.4.2` / `2.5.0`) and MediaPipe. Upscaling class probabilities before the alpha ramp did not fix it (IoU `0.99875`, 4× slower on 12 MP). Any fix would require a different model or post-processing/refinement pass. |
| **Content-Task Latency (`repack=OFF` TTFT & Summary Length)** | Medium | `Q4_K_M repack=OFF` took `22.24 s` TTFT on a 280-word summary and emitted 5 bullets despite asking for 2 (`Task8Step6Runner`). Mitigate in the **pre-Task 4.4 gate**: benchmark `repack=OFF` vs `ON` with load-on-demand/unload-after, enforce token limits/stricter prompts/trimming, add progress/cancel UX for `> ~5 s` tasks, and tune chunk size. |

---

## 17. Development Tasks for Coding Agents

### Epic 1: Model Engine, Registry & Inference (`:engine:llm`, `:domain:skills`)
* **Task 1.1:** Set up CMake and Android NDK build scripts to compile `llama.cpp` for `arm64-v8a` with ARM NEON and FP16 flags. Include R8 proguard rules.
* **Task 1.2:** Write JNI wrapper functions (`loadWithOptions` with `use_extra_bufts=false`, `prepareWithConfig`, `freeContextOnly`, `clearKvCache`, `unload`). *(Debug-only `classifyWithGrammar` and prompt-state save/restore stay out of the production `LlmEngine` API.)*
* **Task 1.3:** Implement `SkillRegistry` in `:domain:skills` as the **single source of truth per skill**: keywords/synonyms (including Hinglish), required/optional slots with defaults, allowed values, color-name $\rightarrow$ hex and passport preset tables, and unsupported notes. `SkillRegistry` drives:
  1. `SkillPreRouter` (deterministic Kotlin keyword/synonym pre-router and obvious out-of-scope rejection),
  2. `SlotCompletenessGate` (checks required slots and decides deterministically whether to dispatch, ask clarification with action chips/options, or decline via `Unsupported`), and
  3. `SkillRequestBuilder` + `SkillDispatcher` (typed execution requests, unit conversion, validation, warnings, and executor binding).
* **Task 1.4:** Implement production `LlmEngine` interface and `LlamaCppEngine` Kotlin class (**`Qwen 2.5-1.5B-Instruct Q4_K_M` v1.0 default**, `Q3_K_M` optional low-RAM fallback, `repack=OFF`, `n_ctx=2048`, `n_batch=512`) with lazy loading, idle/`>8 MP` unload, shared `Mutex` with the image pipeline, flow streaming, and `ModelMissing` state. **Routing no longer uses the SLM; onboarding routing prompt-state persistence is retired.** *(Task 8 signed off via sealed round 2 deterministic routing: `0/40` wrong, `17/21` `CLEAR` w/o chips, `12/12` vague→ask/chips, `2.98 ms` avg.)*
* **Task 1.5:** *(Retired as a routing requirement after Task 8 Step 4; kept as debug/historical utility)* Registry-driven prompt/GBNF generator (`RegistryPromptAndGbnfGenerator`) converting `SkillRegistry` schemas into deterministic prompts and compact GBNF grammars.
* **Task 1.6:** *(Superseded by deterministic `SlotCompletenessGate` + `SkillRequestBuilder`)* Validate `RoutingResult.Dispatch` into typed `SkillExecutionRequest` objects, populate canonical defaults, normalize colors/presets, convert units at 300 DPI, reject invalid values, and surface warnings for unhandled slots.

### Epic 2: Model Delivery & Storage (`:core:modeldelivery`, `:core:storage`)
* **Task 2.1:** Implement `PadModelDeliveryManager` listening to `fast-follow` download states using Android Play Core.
* **Task 2.2:** Build `SafModelImporter` allowing users to select a `.gguf` file via `ActivityResultContracts.OpenDocument`, copying it with SHA-256 integrity verification.
* **Task 2.3:** Implement `SessionCacheManager` managing staging directories in `cacheDir` and handling non-destructive file saving via SAF `CreateDocument`.
* **Task 2.4:** Integrate `com.github.requery:sqlite-android:3.49.0` (pinned via JitPack; consider vendoring AAR in-repo) using the **direct `SQLiteOpenHelper` / `SQLiteDatabase` API** with FTS5 virtual tables and `AmountQueryNormalizer` (Room dropped from FTS5 scope per Spike 4).

### Epic 3: Image Studio Tools (`:engine:image`, `:domain:skills`)
* **Task 3.1:** Integrate plain LiteRT (`com.google.ai.edge.litert`) image segmentation using the Selfie Multiclass TFLite model (loaded from a dedicated small `install-time` asset pack `:image_model_pack`, not `:ai_model_pack`).
* **Task 3.2:** Implement `CanvasTransformTool` for background compositing, aspect ratio cropping (1:1, 3:5), and scaling.
* **Task 3.3:** Compile minimal OpenCV Android `.so` (photo + imgproc) and implement `OpenCvInpaintingTool` for classical patch-cloning. **Implementation notes from Spike B:** fill a **tight mask inside the user's box** (ellipse or feathered shape), not the full rectangle, to avoid a seam; operate strictly on a **cropped ROI** (never the full multi-megapixel image); **always show a preview** before saving.
* **Task 3.4:** *(Implemented on `feat/phase2-task3-4-passport-crop`; pending Redmi 4-photo export confirmation)* Implement `PassportPhotoSkill` orchestrating segmentation, background color fill, cropping, and binary-search JPEG compression (max 7 iters), plus production quality/geometry rules:
  * Head-aware crop using the `hair` and `face-skin` segmentation classes (`HeadAwareCropper`, preset `headHeightRange` from `PassportPresetTable`: US verified `50–69%`, India/UK/Schengen-EU fallback `50–69%` marked `UNVERIFIED`), headroom above hair, background-color padding instead of clipping, and `2.0x` max upscale clamp.
  * Keep only the largest connected foreground region before compositing to eliminate stray background island artifacts.
  * Return `PassportPhotoResult` (`typealias PassportResult`) with `image`, `measuredHeadFraction` (`headFractionMessage`, e.g. `"head is 58% of the photo"`), and warnings (`NO_FACE_FOUND`, `FACE_TOO_SMALL`, approximate `NOT_FRONTAL`, `MULTIPLE_PEOPLE`, approximate `IMAGE_TOO_BLURRY`/`IMAGE_TOO_DARK`, `UPSCALE_EXCEEDS_LIMIT`, `UNVERIFIED_HEAD_RANGE`).
* **Task 3.5:** *(Implemented & Redmi-verified on `feat/phase2-task3-5-recolor`; pending user export confirmation before merge)* Implement `GarmentRecolorSkill` isolating the `CLOTHES` class mask (`GarmentRecolorEngine`: largest foreground person, skin/hair/bg hard-excluded, secondary regions `>= 15%` kept, feathered edge), strip-based perceptual **Oklab** recoloring (handles white/black/grey achromatic sources with monotonic shading preservation + `sRGB` LUTs, max 1 extra full-size buffer + small strip buffer), honest warnings (`NO_CLOTHES_FOUND`, `TINY_CLOTHES_AREA`, `LOW_MASK_CONFIDENCE`, `ALL_VISIBLE_CLOTHING_RECOLORED`), FR-06 non-destructive preview, and `RecolorGarment` wired into `SkillDispatcher`.

### Epic 4: Document Studio Tools (`:engine:document`, `:domain:skills`)
* **Task 4.1:** *(Implemented & Redmi-verified on `feat/phase2-task4-1-docx`; pending user confirmation before merge)* Build `SaxDocxExtractor` using Android `XmlPullParser` to stream paragraphs, headings (`w:pStyle` / `w:outlineLvl`), lists (`w:numPr`), tables (`w:tbl`/`w:tr`/`w:tc`), line breaks/tabs, footnotes, headers/footers, and tracked changes (`w:ins` kept, `w:del` excluded, `TRACKED_CHANGES_PRESENT` warning) behind shared `DocumentExtractor` interface + `DocumentExtractorFactory`, emitting ~3,000-char / explicit-page-break `DocumentPage` sections with zip-bomb/XXE/encryption/legacy-`.doc`/timeout guards.
* **Task 4.2:** Integrate `PdfTextExtractor` backed by `PdfiumTextExtractor` (`libpdfium.so` `chromium/8230` / `162.0.8230.0` non-V8 + `libdailytool_pdfium.so`). **Implementation notes from Spike C2:** pass PDFs by `ParcelFileDescriptor` (`dup()` + `pread()` inside `FPDF_LoadCustomDocument`); guard all PDFium calls with a single mutex; distinguish `PASSWORD_REQUIRED`, `WRONG_PASSWORD`, `CORRUPTED`, and `IO_ERROR`; keep `engine/document/consumer-rules.pro` (`PdfiumNative { native <methods>; }`); prefer `FPDFText_GetLooseCharBox` (em-box/advance bounds) over tight `FPDFText_GetCharBox` so punctuation/descenders stay on-line and narrow digits/commas don't split; normalize `\u00A0`→`' '` and strip `\u2060`; keep column-clustering heuristic for multi-column pages (note: short full-width footers narrower than the gutter currently land at the end of column 0 — refine in Task 4.2); wide-tracked uppercase headings (e.g. `ABOUT THIS EDITION`) remain spaced; low text-yield cover pages (`chars=0`) trigger Task 4.3 OCR fallback. *(PDFBox-Android history retained in Section 14.1; reverted in `9f8d019`.)*
  * **PDFium update policy:** Check [`bblanchon/pdfium-binaries`](https://github.com/bblanchon/pdfium-binaries/releases) for a newer non-V8 tag **before each release and at least quarterly**. Keep version, download URL, and SHA-256 hashes in [`gradle/pdfium.properties`](gradle/pdfium.properties) (`:engine:document:verifyPdfiumChecksum` enforces the pinned `libpdfium.so` SHA-256 offline on every build; follow the manual update steps in that file). After any bump, re-run the PDF tests (unit + Redmi Spike C2), the 16 KB check (`PT_LOAD` and `GNU_RELRO`), and the APK + `bundletool` Play download size check.
* **Task 4.3:** Build `PdfRendererOcrBridge` rendering individual PDF pages to Bitmaps and passing them to bundled `MlKitTextRecognition` (`com.google.mlkit:text-recognition:16.0.1`). **Implementation requirements from Spike A:**
  * Manifest exception: keep `tools:node="remove"` for `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` only (do not drop `verifyReleaseNoInternetPermission`).
  * R8 keep rule (required because `firebase-components:16.1.0` omits `{ <init>(); }` under R8 full mode): `-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }`.
  * Sort OCR lines by bounding box **row-wise** (group by overlapping vertical band / `top`, then order left-to-right by `left`) rather than using raw `visionText.text` block order, which interleaves table/receipt columns.
  * Normalize spurious OCR spaces inside numbers, dates, and phone numbers (e.g., `"1,971. 50"` → `"1,971.50"`, `"19/ 12/2026"` → `"19/12/2026"`, `"18 : 42:15"` → `"18:42:15"`, `"080-4123- 7890"` → `"080-4123-7890"`).
  * Mark all OCR-derived amounts and dates as **"approximate, verify"** in UI/results.
  * Never apply **Smart Patch** or destructive edits based solely on OCR text.
  * If a page's OCR confidence or text yield is low, automatically **retry at 90°, 180°, and 270°** and keep the best result.
  * Handle **`₹`** explicitly: ML Kit Latin does not recognize the Indian Rupee glyph; treat a leading `7`/`R`/`F`/`3` before an amount as a possible rupee sign cue, **but never auto-correct digits**.
* **Task 4.4 (Pre-Gate + Implementation):** **Gate before implementation (on `Redmi Note 10 Lite`, `Q4_K_M`):**
  * **(a) `repack=OFF` vs `repack=ON` for content tasks:** Compare prefill speed, load time, and peak `VmHWM` with the model loaded **only during the content task and unloaded afterwards** (now that image tools and routing never keep the model resident).
  * **(b) Summary length control:** Token limit (`maxTokens`), stricter prompt format (e.g., hard bullet/sentence count), and deterministic Kotlin post-trimming (after `Task8Step6Runner` produced 5 bullets when asked for 2).
  * **(c) Progress / cancel UX:** Progress indicator and cooperative flow cancellation for content tasks running longer than `~5 s` (since 280-word prefill alone took `22.2 s` at `repack=OFF`).
  * **(d) Chunk size for long documents:** Benchmark safe per-pass token chunk size (`n_ctx = 2048` cannot hold 8 pages) and hierarchical map-reduce summary latency.
  * Then implement `DocumentSummarySkill` managing single-chunk vs. hierarchical token-budget summarization.
* **Task 4.5:** Implement `SmartPatchSkill` generating contextual diffs and one-tap copyable replacement text blocks.

### Epic 5: Presentation & Workspace UI (`:feature:studio`)
* **Task 5.1:** Build `StudioViewModel` implementing the unified MVI state machine (`SessionState`, `ActiveFile`, `HistoryStack`, `PendingPreview`) with `SkillExecutionResult` error handling.
* **Task 5.2:** Build `ModelPendingScreen` displaying download progress, sample capability cards, and SAF import button. **Note:** image tools do **not** require the `:ai_model_pack` LLM download and remain usable while the LLM pack is pending.
* **Task 5.3:** Implement `PinnedFileHeader` Compose component showing active file thumbnail, file details, and action menu.
* **Task 5.4:** Build `ChatTimeline` displaying user messages, assistant rationale, and interactive `ResultCard` components with 48dp a11y targets.
* **Task 5.5:** Implement expandable `StudioInspectionSheet` featuring an interactive Before/After split comparison slider for images and side-by-side diff view for documents.

---

## 18. "Make It Good" Backlog (Non-Blocking)
Items intentionally deferred out of the Task 8 routing gate so they do not block progress:
* **Verify India passport/visa preset (`PassportPresetTable.INDIA`):** Currently marked `UNVERIFIED` (CGI Toronto PDF returned a Cloudflare challenge; conflicting specs across North America missions `2×2 in / 51×51 mm` vs Passport Seva/CGI Auckland `35×45 mm / 630×810 px` vs Indian Visa Online `1:1 350–1000 px`). User will verify official pages manually and decide whether to split into separate presets.
* **Mask quality on light-on-light clothing:** Revisit LiteRT `1.4.2` jeans/background patchiness during the dependency-upgrade task (upscale class probabilities before alpha ramp; evaluate LiteRT 2.x).
* **Head-aware crop (`PassportPhotoSkill`):** Use `hair` + `face-skin` segmentation classes so head framing hits target percentages with headroom margin instead of naive center crop.
* **Extra photo operations (v1.0 candidates):** Rotate (90°/180°/270°), horizontal/vertical flip, and grayscale/B&W conversion.
* **Edge-aware mask refinement (guided filter or similar):** Refine both the clothes mask and the background mask to smooth blocky edges (e.g., blocky edge at the suit man's left shoulder in `Large size.jpg`).
* **Recolor: white/light clothes to dark targets stay too light:** White shirt to `"maroon"` reads brick red and to `"navy"` reads cobalt; raise the lightness-shift strength toward `1.0` when the lightness gap is large.
* **Recolor: white shirt under a jacket barely changes with a red target:** The warning `"all visible clothing recolored"` can then be inaccurate.
* **Recolor: jacket and shirt share one mean lightness:** Compute mean garment lightness per connected region or per brightness cluster.
* **Inpainting: no automatic object detection:** The user supplies a bounding box; the Phase 3 UI will offer tap/drag box selection.
* **Inpainting: large-area fill quality (`> ~15%` of the image side):** Produces streaks/blocks, especially across hair-to-background edges. Options for v1.1: patch-based (PatchMatch) fill, or a small on-device inpainting model (LaMa-class — check licence and size). Until then keep the `LARGE_AREA` warning, and in the UI ask for confirmation before running a large fill. Product wording: **"small blemishes and marks"**, not **"object removal"**.
* **Wider Hinglish coverage:** Expand colloquial Hinglish verbs, typos, and mixed-script phrasing beyond the initial registry set.
* **Devanagari / other-script OCR (v1.1):** Evaluate adding `com.google.mlkit:text-recognition-devanagari` (or other non-Latin script packs / on-demand asset delivery) and proper `₹` recognition in v1.1.
* **Isolate PDF parsing in a separate process (untrusted input):** Move `PdfiumTextExtractor` behind a bound `android:isolatedProcess="true"` / dedicated helper process (receiving only a read-only `ParcelFileDescriptor`) so a parser crash or memory bug in an untrusted PDF cannot compromise the main app process.
* **Real-world PDF samples for Task 4.2:** Add and verify extraction quality against an invoice PDF with a multi-column table, a scanned-page PDF (OCR fallback check), and a fillable/acroform PDF.
* **Footer text placement in multi-column layouts:** Short full-width footers narrower than the detected column gutter currently append to the end of column 0 (`PdfTextLayout.kt`); detect bottom-band full-width lines by vertical position/margin alignment so they stay below all columns.
* **DOCX numbered lists extract as bullets:** `ListNumber` / `w:numPr` items currently render with `- ` bullets instead of `1. / 2. / 3.` because `word/numbering.xml` is not tracked (display only; content and search are unaffected).
* **OCR: sideways photo orientation from line angles:** Sideways receipts without EXIF can pass ML Kit's confidence threshold at `0°` (`conf=0.75`), causing portrait-space line boxes to collapse rows into long lines (search still works).
* **OCR: `AMOUNT_UNCERTAIN` over-flags plain numbers:** Standalone 3-digit amounts starting with `3`/`7` (e.g. `"350.00"`) can trigger false-positive `AMOUNT_UNCERTAIN` flags.
* **OCR: second-pass recognizer for low-quality prints:** Evaluate an optional secondary recognizer or preprocessing pass for degraded dot-matrix/thermal scans.
* **OCR: digit accuracy on dot-matrix/thermal prints:** Improve handling of `6↔8`, `1↔l`, `0↔O`, and `₹` glyph confusion beyond whitespace cleanup and warning flags.
* **Privacy demo with Airplane Mode ON before launch:** Perform a manual on-device Airplane Mode verification pass (previous Task 4.3 Redmi check ran with `airplane_mode_on=0` / Wi-Fi connected, though zero network permissions and `0` telemetry rows were verified).
* **Summary: `repack` ON vs OFF rule for content tasks:** Decide whether to enable `repack` during load-on-demand content tasks to cut TTFT without exceeding the RAM ceiling.
* **Summary: bullet-count compliance (`N` bullets):** Enforce exact bullet counts via prompt refinement, grammar, or deterministic Kotlin post-trimming.
* **Summary: instant extractive summary without the model:** Provide a fast zero-LLM extractive summary fallback for instant previews or while the LLM pack is pending.
* **Summary: UX thresholds for long tasks:** Define clear time thresholds, progress messaging, and cancel affordances for multi-chunk content tasks.
* **Smart Patch: in-place editing of original PDF/DOCX is out of scope for v1.0:** Users receive a clean edited copy (`name_edited.txt`, `.md`, `.pdf`). Decide whether to add DOCX output after PDF export (Task 4.6) is reviewed.
* **DOCX export (v1.1 candidate):** Exporter-only addition reusing `DocumentParagraph` / `PatchSession` output (no extractor or model changes).
* **PDF export: font fallback warnings are device-dependent:** Verify Tamil/Devanagari rendering and `Paint.hasGlyph` missing-glyph warnings on a second Android device with a different system font set.
* **Real image-background replacement:** Currently `RemoveBackgroundSkillExecutor` falls back to solid color and emits the warning `"image backgrounds are not supported; used solid color"` when `replacementImageId` is requested. Add real user-selected image compositing (fit/crop scaling, lighting/edge blend, and EXIF handling) in a future release.
* **Calculator tool for arithmetic:** Small offline models miscalculate multi-digit arithmetic (e.g., `"What is 17 * 24?"` answered `384` instead of `408`). Add a deterministic local calculator/expression evaluator tool invoked before chat for pure math expressions.
* **Evaluate a better multilingual model for Tamil and other Indian languages:** Benchmark candidate small offline models (check Tamil/Indic script support, model size, licence, peak RAM within the `1.7 GB` budget, and token speed on Redmi Note 10 Lite) compared to `Qwen 2.5 1.5B Q4_K_M` (which produced garbled Tamil script and mixed-script output during 3B verification).
* **In-place editing (future evaluation):** Re-evaluate safe in-place editing of original PDF/DOCX files vs. edited-copy export (`name_edited.txt`, `.md`, `.pdf`) after v1.0 feedback.
