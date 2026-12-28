# Keep OpenCvInpaintNative class and native method signature so JNI symbol
# Java_io_github_premkumar4701_dailytool_engine_image_inpaint_OpenCvInpaintNative_nativeInpaint
# remains resolvable under R8.
-keepclasseswithmembers class io.github.premkumar4701.dailytool.engine.image.inpaint.OpenCvInpaintNative {
    native <methods>;
}
