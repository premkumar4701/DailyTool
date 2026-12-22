# `image_model_pack` Assets Drop-in Directory

This directory is packaged into the `:image_model_pack` Play Asset Delivery (`install-time`) module (`packName = "image_models"`).

## Required Model Asset (Gitignored)
- **Filename:** `selfie_multiclass_256x256.tflite`
- **Size:** `16,371,837` bytes (`15.61 MiB`)
- **SHA-256:** `c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0`
- **Source / License:** MediaPipe Selfie Multiclass 256x256 (`float32`, 6-class segmentation) from Google AI Edge / MediaPipe Solutions Image Segmenter models (Apache 2.0).

## Local Setup & Testing
1. Place `selfie_multiclass_256x256.tflite` in this directory (`*.tflite` is gitignored):
   - `image_model_pack/src/main/assets/selfie_multiclass_256x256.tflite`
2. For plain **debug APK** builds (`./gradlew assembleDebug` / `installDebug`, which do not package Play Asset Delivery packs), also keep a local gitignored copy in:
   - `app/src/debug/assets/selfie_multiclass_256x256.tflite`
3. Build the release Android App Bundle (base APK contains zero `.tflite` assets):
   ```bash
   ./gradlew bundleRelease
   ```
4. Build local-testing APKs and install onto a physical device using `bundletool`:
   ```bash
   bundletool build-apks \
     --bundle=app/build/outputs/bundle/release/app-release.aab \
     --output=dailytool-image-local.apks \
     --local-testing
   bundletool install-apks --apks=dailytool-image-local.apks
   ```
