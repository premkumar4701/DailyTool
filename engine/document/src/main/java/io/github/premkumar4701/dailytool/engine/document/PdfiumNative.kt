package io.github.premkumar4701.dailytool.engine.document

internal object PdfiumNative {
    const val RESULT_OK = 0
    const val RESULT_PASSWORD_REQUIRED = 1
    const val RESULT_WRONG_PASSWORD = 2
    const val RESULT_CORRUPTED = 3
    const val RESULT_IO_ERROR = 4

    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("dailytool_pdfium")
    }

    @JvmStatic
    external fun nativeOpenFd(fd: Int, password: String?, outHandle: LongArray): Int

    @JvmStatic
    external fun nativePageCount(handle: Long): Int

    /**
     * Returns `[int[] codepoints, float[] boxes, int[] flags, float[] pageSize]`
     * where `boxes` stores 4 floats per char (`left, top, right, bottom` in
     * top-down page coordinates) and `pageSize` is `[width, height]`.
     */
    @JvmStatic
    external fun nativeExtractPage(handle: Long, pageIndex: Int): Array<Any>?

    @JvmStatic
    external fun nativeClose(handle: Long)
}
