# App-level R8 keep rules.
# Start from library-provided consumer rules (litert, requery sqlite-android,
# play asset-delivery-ktx, and :engine:llm/consumer-rules.pro).
# Add rules here only when R8 builds or runtime testing prove they are needed.

# Bundled ML Kit (firebase-components:16.1.0) keeps ComponentRegistrar classes
# without <init>(), which strips no-arg constructors under R8 full mode.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

# PDFBox-Android 2.0.27.0 references optional JPEG2000 decoder class not on classpath.
-dontwarn com.gemalto.jp2.JP2Decoder
