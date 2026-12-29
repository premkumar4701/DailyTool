package io.github.premkumar4701.dailytool.engine.document.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.Closeable
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single-slot bitmap holder guaranteeing at most ONE page bitmap is alive at
 * any point during rendering + OCR. Pure Kotlin generic so JVM tests can
 * verify the one-bitmap-at-a-time invariant with fake handles.
 */
class SingleBitmapSlot<T>(
    private val widthOf: (T) -> Int,
    private val heightOf: (T) -> Int,
    private val create: (width: Int, height: Int) -> T,
    private val recycle: (T) -> Unit,
) : Closeable {
    private var current: T? = null

    fun acquire(width: Int, height: Int): T {
        val existing = current
        if (existing != null && widthOf(existing) == width && heightOf(existing) == height) {
            return existing
        }
        // Strictly recycle the previous bitmap BEFORE allocating the new one.
        if (existing != null) {
            current = null
            recycle(existing)
        }
        val created = create(width, height)
        current = created
        return created
    }

    override fun close() {
        val existing = current
        if (existing != null) {
            current = null
            recycle(existing)
        }
    }
}

/**
 * Renders PDF pages needing OCR one page at a time via built-in [PdfRenderer]
 * into a single reused bitmap (~300 DPI equivalent, long side capped at 3,000 px,
 * white background fill), and also OCRs JPG/PNG document photos with EXIF rotation
 * applied first.
 */
class PdfRendererOcrBridge(
    private val recognizer: OcrRecognizer = MlKitOcrRecognizer(),
    private val targetDpi: Float = DEFAULT_TARGET_DPI,
    private val maxLongSidePx: Int = DEFAULT_MAX_LONG_SIDE_PX,
) : PageOcrBridge {

    private var pdfFd: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var imageProvider: (() -> Pair<Bitmap, Int>)? = null

    private val bitmapSlot = SingleBitmapSlot<Bitmap>(
        widthOf = { it.width },
        heightOf = { it.height },
        create = { w, h -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) },
        recycle = { bmp -> if (!bmp.isRecycled) bmp.recycle() },
    )

    fun openPdf(fd: ParcelFileDescriptor) {
        closePdf()
        val dup = fd.dup()
        try {
            pdfRenderer = PdfRenderer(dup)
            pdfFd = dup
        } catch (t: Throwable) {
            try { dup.close() } catch (_: Throwable) {}
            throw t
        }
    }

    fun setImageSource(fd: ParcelFileDescriptor) {
        val dup = fd.dup()
        imageProvider = {
            dup.use { pfd ->
                decodeSingleBoundedBitmapWithExif(pfd, maxLongSidePx)
            }
        }
    }

    fun setImageSource(context: Context, uri: Uri) {
        imageProvider = {
            val exifRotation = context.contentResolver.openInputStream(uri)?.use { stream ->
                readExifRotationDegrees(ExifInterface(stream))
            } ?: 0
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxLongSidePx)
            val decodeOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSize
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: error("Failed to decode image document.")
            decoded to exifRotation
        }
    }

    override fun ocrPdfPage(
        pageIndex: Int,
        pageNum: Int,
        totalPages: Int,
        isCancelled: () -> Boolean,
    ): OcrPageResult? {
        if (isCancelled()) return null
        val renderer = pdfRenderer ?: return null
        if (pageIndex !in 0 until renderer.pageCount) return null

        val t0 = SystemClock.elapsedRealtime()
        val page = renderer.openPage(pageIndex)
        val bitmap: Bitmap
        val targetW: Int
        val targetH: Int
        try {
            val scaled = computeRenderSize(page.width, page.height, targetDpi, maxLongSidePx)
            targetW = scaled.first
            targetH = scaled.second
            bitmap = bitmapSlot.acquire(targetW, targetH)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        } finally {
            page.close()
        }

        if (isCancelled()) return null
        val scored = OcrRotationStrategy.recognizeWithRetry(
            recognizer = recognizer,
            bitmapHandle = bitmap,
            baseRotationDegrees = 0,
            pageWidthForLayout = targetW.toFloat(),
            isCancelled = isCancelled,
        ) ?: return null

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
        return OcrPageResult(
            pageNum = pageNum,
            text = scored.layout.text,
            lines = scored.layout.lines,
            rotationUsed = scored.rotationUsed,
            score = scored.score,
            columnCount = scored.layout.columnCount,
            hasUncertainAmount = scored.layout.hasUncertainAmount,
            confidence = scored.meanConfidence,
            elapsedMs = elapsedMs,
        )
    }

    override fun ocrImage(isCancelled: () -> Boolean): OcrPageResult? {
        if (isCancelled()) return null
        val provider = imageProvider ?: return null
        val t0 = SystemClock.elapsedRealtime()
        val (bitmap, exifRotation) = provider()
        return try {
            if (isCancelled()) return null
            val scored = OcrRotationStrategy.recognizeWithRetry(
                recognizer = recognizer,
                bitmapHandle = bitmap,
                baseRotationDegrees = exifRotation,
                pageWidthForLayout = if (exifRotation == 90 || exifRotation == 270) bitmap.height.toFloat() else bitmap.width.toFloat(),
                isCancelled = isCancelled,
            ) ?: return null

            val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            OcrPageResult(
                pageNum = 1,
                text = scored.layout.text,
                lines = scored.layout.lines,
                rotationUsed = scored.rotationUsed,
                score = scored.score,
                columnCount = scored.layout.columnCount,
                hasUncertainAmount = scored.layout.hasUncertainAmount,
                confidence = scored.meanConfidence,
                elapsedMs = elapsedMs,
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun closePdf() {
        val r = pdfRenderer
        if (r != null) {
            pdfRenderer = null
            try { r.close() } catch (_: Throwable) {}
        }
        val fd = pdfFd
        if (fd != null) {
            pdfFd = null
            try { fd.close() } catch (_: Throwable) {}
        }
    }

    override fun close() {
        closePdf()
        bitmapSlot.close()
        imageProvider = null
        recognizer.close()
    }

    private fun decodeSingleBoundedBitmapWithExif(
        pfd: ParcelFileDescriptor,
        maxSide: Int,
    ): Pair<Bitmap, Int> {
        val exifRot = try {
            FileInputStream(pfd.fileDescriptor).use { fis ->
                try { fis.channel.position(0L) } catch (_: Throwable) {}
                readExifRotationDegrees(ExifInterface(fis))
            }
        } catch (_: Throwable) {
            0
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        FileInputStream(pfd.fileDescriptor).use { fis ->
            try { fis.channel.position(0L) } catch (_: Throwable) {}
            BitmapFactory.decodeStream(fis, null, bounds)
        }
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        val decodeOpts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = sampleSize
        }
        val decoded = FileInputStream(pfd.fileDescriptor).use { fis ->
            try { fis.channel.position(0L) } catch (_: Throwable) {}
            BitmapFactory.decodeStream(fis, null, decodeOpts)
        } ?: error("Failed to decode image document.")
        return decoded to exifRot
    }

    private fun readExifRotationDegrees(exif: ExifInterface): Int = when (
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

    companion object {
        const val DEFAULT_TARGET_DPI = 300f
        const val DEFAULT_MAX_LONG_SIDE_PX = 3_000

        /**
         * Computes pixel dimensions targeting `targetDpi` from PDF points (`1/72 in`),
         * capping the longer edge at `maxLongSidePx`.
         */
        fun computeRenderSize(
            pageWidthPt: Int,
            pageHeightPt: Int,
            targetDpi: Float = DEFAULT_TARGET_DPI,
            maxLongSidePx: Int = DEFAULT_MAX_LONG_SIDE_PX,
        ): Pair<Int, Int> {
            val rawW = (pageWidthPt * targetDpi / 72f).coerceAtLeast(1f)
            val rawH = (pageHeightPt * targetDpi / 72f).coerceAtLeast(1f)
            val longSide = max(rawW, rawH)
            val scale = if (longSide > maxLongSidePx) maxLongSidePx.toFloat() / longSide else 1f
            return (rawW * scale).roundToInt().coerceAtLeast(1) to
                (rawH * scale).roundToInt().coerceAtLeast(1)
        }

        fun computeInSampleSize(width: Int, height: Int, maxLongSidePx: Int): Int {
            var sample = 1
            val longSide = max(width, height)
            while (longSide / (sample * 2) >= maxLongSidePx) {
                sample *= 2
            }
            return sample
        }
    }
}
