package io.github.premkumar4701.dailytool.engine.image.inpaint

/**
 * Minimal JNI binding to statically linked OpenCV (core, imgproc, photo).
 * Exposes only ROI inpainting (TELEA or Navier-Stokes).
 */
object OpenCvInpaintNative {
    const val METHOD_TELEA = 0
    const val METHOD_NS = 1

    init {
        System.loadLibrary("dailytool_inpaint")
    }

    /**
     * Inpaints [roiArgb] (ARGB_8888, size >= width * height) in-place using [mask]
     * (8-bit single-channel, non-zero pixels are inpainted). Callers must pass only
     * a cropped ROI, never a full multi-megapixel photo.
     */
    fun inpaint(
        roiArgb: IntArray,
        width: Int,
        height: Int,
        mask: ByteArray,
        method: Int = METHOD_TELEA,
        radius: Double = 3.0
    ): Boolean = nativeInpaint(roiArgb, width, height, mask, method, radius)

    private external fun nativeInpaint(
        roiArgb: IntArray,
        width: Int,
        height: Int,
        mask: ByteArray,
        method: Int,
        radius: Double
    ): Boolean
}
