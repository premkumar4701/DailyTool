package io.github.premkumar4701.dailytool.engine.image

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.github.premkumar4701.dailytool.engine.image.model.ImageQualityMetrics
import io.github.premkumar4701.dailytool.engine.image.model.JpegCompressionResult
import io.github.premkumar4701.dailytool.engine.image.model.PixelBox
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure JVM-testable rectangle describing a center-crop region in source pixel coordinates.
 */
data class CropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

/**
 * Deterministic Canvas & JPEG transformation utilities for Image Studio pipelines.
 */
object CanvasTransformTool {

    /**
     * Computes a centered crop rectangle preserving [aspectWidth]:[aspectHeight] inside [srcWidth]x[srcHeight].
     */
    fun calculateCenterCropRect(
        srcWidth: Int,
        srcHeight: Int,
        aspectWidth: Int,
        aspectHeight: Int
    ): CropRect {
        require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive." }
        require(aspectWidth > 0 && aspectHeight > 0) { "Aspect ratio must be positive." }

        val targetAspect = aspectWidth.toDouble() / aspectHeight.toDouble()
        val srcAspect = srcWidth.toDouble() / srcHeight.toDouble()

        return if (srcAspect > targetAspect) {
            val cropW = (srcHeight * targetAspect).roundToInt().coerceIn(1, srcWidth)
            val left = (srcWidth - cropW) / 2
            CropRect(left = left, top = 0, width = cropW, height = srcHeight)
        } else {
            val cropH = (srcWidth / targetAspect).roundToInt().coerceIn(1, srcHeight)
            val top = (srcHeight - cropH) / 2
            CropRect(left = 0, top = top, width = srcWidth, height = cropH)
        }
    }

    /**
     * Bounded binary-search JPEG quality optimization loop (FR-04 / Section 10).
     *
     * Searches `[qMin, qMax]` in at most [maxIterations] steps to find the highest JPEG quality whose
     * encoded payload is `<= targetMaxBytes`, stopping early once within [tolerancePercent] below target.
     */
    fun binarySearchJpegQuality(
        targetMaxBytes: Int,
        tolerancePercent: Int = 5,
        maxIterations: Int = 7,
        qMin: Int = 20,
        qMax: Int = 95,
        encodeAtQuality: (Int) -> ByteArray
    ): JpegCompressionResult {
        require(targetMaxBytes > 0) { "targetMaxBytes must be positive." }
        require(qMin in 1..qMax && qMax <= 100) { "Invalid quality bounds: [$qMin, $qMax]" }
        require(maxIterations >= 1) { "maxIterations must be >= 1." }

        val lowerToleranceBytes = (targetMaxBytes * (1.0 - tolerancePercent / 100.0)).toInt()

        // Fast-path: if max quality already fits within budget, return in 1 iteration.
        val maxBytes = encodeAtQuality(qMax)
        if (maxBytes.size <= targetMaxBytes) {
            return JpegCompressionResult(
                bytes = maxBytes,
                quality = qMax,
                iterations = 1,
                withinTargetBudget = true
            )
        }

        var low = qMin
        var high = qMax - 1
        var iterations = 1
        var bestValidBytes: ByteArray? = null
        var bestValidQuality = qMin
        var lastBytes = maxBytes
        var lastQuality = qMax

        while (low <= high && iterations < maxIterations) {
            val mid = (low + high) / 2
            val candidate = encodeAtQuality(mid)
            iterations++
            lastBytes = candidate
            lastQuality = mid

            if (candidate.size <= targetMaxBytes) {
                bestValidBytes = candidate
                bestValidQuality = mid
                if (candidate.size >= lowerToleranceBytes) {
                    break
                }
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        if (bestValidBytes != null) {
            return JpegCompressionResult(
                bytes = bestValidBytes,
                quality = bestValidQuality,
                iterations = iterations,
                withinTargetBudget = true
            )
        }

        // Fallback if even qMin exceeded targetMaxBytes or loop exhausted before hitting <= targetMaxBytes.
        val fallbackBytes = if (lastQuality == qMin) lastBytes else encodeAtQuality(qMin).also { iterations++ }
        return JpegCompressionResult(
            bytes = fallbackBytes,
            quality = qMin,
            iterations = iterations,
            withinTargetBudget = fallbackBytes.size <= targetMaxBytes
        )
    }

    /**
     * Decodes a SAF image URI as a full-resolution ARGB_8888 bitmap with EXIF orientation normalized.
     */
    fun decodeBitmapWithExif(context: Context, uri: Uri): Bitmap {
        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: error("Unable to decode image from URI: $uri")

        val matrix = exifToMatrix(orientation) ?: return decoded
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) {
            decoded.recycle()
        }
        return rotated
    }

    /**
     * Composites [source] over [backgroundColor] using [alphaMask] via Skia PorterDuff operations.
     */
    fun replaceBackground(
        source: Bitmap,
        alphaMask: Bitmap,
        backgroundColor: Int
    ): Bitmap {
        val width = source.width
        val height = source.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcRect = Rect(0, 0, alphaMask.width, alphaMask.height)
        val dstRect = Rect(0, 0, width, height)
        canvas.drawBitmap(alphaMask, srcRect, dstRect, maskPaint)

        val srcInPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(source, 0f, 0f, srcInPaint)

        canvas.drawColor(backgroundColor, PorterDuff.Mode.DST_OVER)
        return output
    }

    /**
     * Returns a copy of [alphaMask] with alpha cleared for every pixel excluded by [keepMask].
     */
    fun applyKeepMaskToAlphaMask(
        alphaMask: Bitmap,
        keepMask: BooleanArray
    ): Bitmap {
        val w = alphaMask.width
        val h = alphaMask.height
        val pixels = IntArray(w * h)
        alphaMask.getPixels(pixels, 0, w, 0, 0, w, h)
        HeadAwareCropper.applyKeepMaskToAlphaPixels(pixels, keepMask)
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Renders [source] onto a `[plan.outputWidth x plan.outputHeight]` canvas filled with
     * [backgroundColor], padding seamlessly whenever [plan.srcRect] extends outside [source].
     */
    fun cropAndPadWithPlan(
        source: Bitmap,
        plan: HeadAwareCropPlan,
        backgroundColor: Int
    ): Bitmap {
        val output = Bitmap.createBitmap(plan.outputWidth, plan.outputHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(backgroundColor)
        if (plan.sampleRect.width > 0 && plan.sampleRect.height > 0 &&
            plan.destRect.width > 0 && plan.destRect.height > 0
        ) {
            val srcRect = Rect(
                plan.sampleRect.left,
                plan.sampleRect.top,
                plan.sampleRect.left + plan.sampleRect.width,
                plan.sampleRect.top + plan.sampleRect.height
            )
            val dstRect = Rect(
                plan.destRect.left,
                plan.destRect.top,
                plan.destRect.left + plan.destRect.width,
                plan.destRect.top + plan.destRect.height
            )
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
        }
        return output
    }

    /**
     * Computes approximate brightness and sharpness metrics on a downscaled preview bitmap,
     * focused on [faceBoxInMask] when available so intentional background bokeh does not trigger
     * a false blur warning.
     */
    fun computeQualityMetricsFromBitmap(
        previewBitmap: Bitmap,
        faceBoxInMask: PixelBox?,
        maskWidth: Int,
        maskHeight: Int
    ): ImageQualityMetrics {
        val w = previewBitmap.width
        val h = previewBitmap.height
        val pixels = IntArray(w * h)
        previewBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val scaledBox = if (faceBoxInMask != null && !faceBoxInMask.isEmpty && maskWidth > 0 && maskHeight > 0) {
            val sx = w.toFloat() / maskWidth.toFloat()
            val sy = h.toFloat() / maskHeight.toFloat()
            PixelBox(
                left = (faceBoxInMask.left * sx).roundToInt().coerceIn(0, w - 1),
                top = (faceBoxInMask.top * sy).roundToInt().coerceIn(0, h - 1),
                right = (faceBoxInMask.right * sx).roundToInt().coerceIn(1, w),
                bottom = (faceBoxInMask.bottom * sy).roundToInt().coerceIn(1, h)
            ).takeIf { it.width >= 8 && it.height >= 8 }
        } else {
            null
        }
        return HeadAwareCropper.computeImageQualityMetrics(
            argbPixels = pixels,
            width = w,
            height = h,
            region = scaledBox
        )
    }

    /**
     * Center-crops [source] to [aspectWidth]:[aspectHeight] and scales to [targetWidthPx]x[targetHeightPx].
     */
    fun cropAndScale(
        source: Bitmap,
        aspectWidth: Int,
        aspectHeight: Int,
        targetWidthPx: Int,
        targetHeightPx: Int
    ): Bitmap {
        val crop = calculateCenterCropRect(source.width, source.height, aspectWidth, aspectHeight)
        val output = Bitmap.createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val srcRect = Rect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height)
        val dstRect = Rect(0, 0, targetWidthPx, targetHeightPx)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return output
    }

    /**
     * Compresses [bitmap] to JPEG within [targetMaxKb] using [binarySearchJpegQuality].
     */
    fun compressJpegBinarySearch(
        bitmap: Bitmap,
        targetMaxKb: Int,
        tolerancePercent: Int = 5,
        maxIterations: Int = 7
    ): JpegCompressionResult {
        val baos = ByteArrayOutputStream(targetMaxKb * 1024)
        return binarySearchJpegQuality(
            targetMaxBytes = targetMaxKb * 1024,
            tolerancePercent = tolerancePercent,
            maxIterations = maxIterations
        ) { quality ->
            baos.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            baos.toByteArray()
        }
    }

    /**
     * Resolves the display file name from a SAF [Uri], falling back to the last path segment.
     */
    fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "passport_output.jpg"
    }

    /**
     * Exports a JPEG payload to `Pictures/<subDir>/` via MediaStore (API 29+) or public Pictures (API 28).
     */
    fun exportJpegToPictures(
        context: Context,
        jpegBytes: ByteArray,
        fileName: String,
        subDir: String = "spike3_output"
    ): Result<String> = runCatching {
        val safeName = if (fileName.endsWith(".jpg", ignoreCase = true) ||
            fileName.endsWith(".jpeg", ignoreCase = true)
        ) {
            fileName
        } else {
            "$fileName.jpg"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = "${Environment.DIRECTORY_PICTURES}/$subDir"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert returned null")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    out.write(jpegBytes)
                } ?: error("Unable to open MediaStore output stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }
            "$relativePath/$safeName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                subDir
            ).apply { mkdirs() }
            val outFile = File(dir, safeName)
            FileOutputStream(outFile).use { it.write(jpegBytes) }
            outFile.absolutePath
        }
    }

    /**
     * Creates a downscaled preview copy for UI display so 12 MP bitmaps are not retained in Compose state.
     */
    fun createPreviewThumbnail(source: Bitmap, maxDimension: Int = 720): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDimension) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val scale = maxDimension.toFloat() / largest.toFloat()
        val w = (source.width * scale).roundToInt().coerceAtLeast(1)
        val h = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    private fun exifToMatrix(orientation: Int): Matrix? {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return null
        }
        return matrix
    }
}
