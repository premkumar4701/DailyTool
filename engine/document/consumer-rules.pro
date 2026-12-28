# Keep PdfiumNative class and native method signatures so JNI symbols
# Java_io_github_premkumar4701_dailytool_engine_document_PdfiumNative_*
# remain resolvable under R8.
-keepclasseswithmembers class io.github.premkumar4701.dailytool.engine.document.PdfiumNative {
    native <methods>;
}
