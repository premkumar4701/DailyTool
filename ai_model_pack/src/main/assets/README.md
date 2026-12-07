# `ai_model_pack` Assets Drop-in Directory

This directory is packaged into the `:ai_model_pack` Play Asset Delivery (`fast-follow`) module (`packName = "ai_models"`).

## Included Verification Asset
- `pad_mmap_probe.bin` (4096 bytes, header `PADMMAP1`): A tiny committed probe file used to verify `AssetPackManager.getPackLocation()` returns an unpacked POSIX `STORAGE_FILES` path readable directly via native `mmap(PROT_READ, MAP_PRIVATE)`.

## Testing with a Real `.gguf` Model Locally
1. Copy your local `.gguf` model (e.g., `qwen2.5-1.5b-instruct-q4_k_m.gguf`) into this directory (`*.gguf` is gitignored).
2. Build the Android App Bundle:
   ```bash
   ./gradlew bundleRelease   # or ./gradlew bundleDebug
   ```
3. Build local-testing APKs and install onto a physical device using `bundletool`:
   ```bash
   bundletool build-apks \
     --bundle=app/build/outputs/bundle/release/app-release.aab \
     --output=dailytool-local.apks \
     --local-testing
   bundletool install-apks --apks=dailytool-local.apks
   ```
4. Launch the app, switch to the **Spike 2 (PAD mmap)** tab, tap **Check Pack Location** / **Fetch Pack**, then **Verify POSIX mmap()** and **Load PAD .gguf via llama.cpp**.
