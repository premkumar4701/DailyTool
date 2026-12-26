package io.github.premkumar4701.dailytool.core.storage.session

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Creates bounded downsampled JPEG previews/thumbnails for staged files so large images
 * (12 MP+) and PDFs (100+ pages) never decode full-resolution bitmaps into memory.
 */
fun interface ThumbnailGenerator {
    fun generate(
        sourceFile: File,
        targetFile: File,
        fileKind: SessionFileKind,
        mimeType: String,
        maxDimensionPx: Int
    ): Boolean
}

/**
 * Android implementation using `BitmapFactory.inSampleSize` for images and `PdfRenderer` page 0
 * for PDFs. Never logs file names or contents.
 */
object AndroidThumbnailGenerator : ThumbnailGenerator {
    private const val THUMB_JPEG_QUALITY = 80

    override fun generate(
        sourceFile: File,
        targetFile: File,
        fileKind: SessionFileKind,
        mimeType: String,
        maxDimensionPx: Int
    ): Boolean {
        if (!sourceFile.exists() || !sourceFile.isFile || maxDimensionPx <= 0) return false
        return runCatching {
            when {
                fileKind == SessionFileKind.IMAGE || mimeType.startsWith("image/") ->
                    generateImageThumbnail(sourceFile, targetFile, maxDimensionPx)
                mimeType.equals("application/pdf", ignoreCase = true) ||
                    sourceFile.extension.equals("pdf", ignoreCase = true) ->
                    generatePdfThumbnail(sourceFile, targetFile, maxDimensionPx)
                else -> false
            }
        }.getOrDefault(false)
    }

    private fun generateImageThumbnail(
        sourceFile: File,
        targetFile: File,
        maxDimensionPx: Int
    ): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return false

        val sampleSize = computeInSampleSize(width, height, maxDimensionPx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val sampled = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOpts) ?: return false
        return writeScaledJpeg(sampled, targetFile, maxDimensionPx)
    }

    private fun generatePdfThumbnail(
        sourceFile: File,
        targetFile: File,
        maxDimensionPx: Int
    ): Boolean {
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return false
                renderer.openPage(0).use { page ->
                    val maxSide = max(page.width, page.height).coerceAtLeast(1)
                    val scale = maxDimensionPx.toFloat() / maxSide.toFloat()
                    val outW = (page.width * scale).roundToInt().coerceAtLeast(1)
                    val outH = (page.height * scale).roundToInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    try {
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return writeJpeg(bitmap, targetFile)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    private fun writeScaledJpeg(
        bitmap: Bitmap,
        targetFile: File,
        maxDimensionPx: Int
    ): Boolean {
        val maxSide = max(bitmap.width, bitmap.height)
        val toSave = if (maxSide > maxDimensionPx) {
            val scale = maxDimensionPx.toFloat() / maxSide.toFloat()
            val outW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val outH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, outW, outH, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }
        return try {
            writeJpeg(toSave, targetFile)
        } finally {
            toSave.recycle()
        }
    }

    private fun writeJpeg(bitmap: Bitmap, targetFile: File): Boolean {
        val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
        var ok = false
        try {
            FileOutputStream(tmp).use { out ->
                ok = bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, out)
                out.flush()
            }
            if (ok) {
                if (targetFile.exists()) targetFile.delete()
                ok = tmp.renameTo(targetFile)
            }
            return ok
        } finally {
            if (!ok && tmp.exists()) {
                tmp.delete()
            }
        }
    }

    internal fun computeInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while ((largest / sample) > maxDimensionPx * 2) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}
