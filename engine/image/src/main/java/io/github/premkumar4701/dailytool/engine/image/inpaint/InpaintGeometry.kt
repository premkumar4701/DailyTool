package io.github.premkumar4701.dailytool.engine.image.inpaint

import io.github.premkumar4701.dailytool.engine.image.CropRect
import io.github.premkumar4701.dailytool.engine.image.model.InpaintWarning
import io.github.premkumar4701.dailytool.engine.image.model.InpaintWarningCode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure Kotlin integer bounding box (`[x1, x2) x [y1, y2)`).
 */
data class InpaintBox(
    val x1: Int,
    val y1: Int,
    val x2: Int,
    val y2: Int
) {
    val width: Int get() = (x2 - x1).coerceAtLeast(0)
    val height: Int get() = (y2 - y1).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/**
 * Result of clamping a user-supplied box to image bounds.
 */
data class ClampedInpaintBox(
    val rawBox: InpaintBox,
    val clampedBox: InpaintBox,
    val overlapFraction: Float,
    val isMostlyOutside: Boolean,
    val isCompletelyOutside: Boolean
)

/**
 * Tight elliptical binary mask (for native OpenCV TELEA) and matching feathered blend weights
 * (strictly `0f` outside the ellipse so every non-masked pixel stays bit-identical).
 */
data class EllipticalInpaintMask(
    val width: Int,
    val height: Int,
    val nativeMask: ByteArray,
    val featherAlpha: FloatArray,
    val maskedPixelCount: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EllipticalInpaintMask) return false
        return width == other.width &&
            height == other.height &&
            maskedPixelCount == other.maskedPixelCount &&
            nativeMask.contentEquals(other.nativeMask) &&
            featherAlpha.contentEquals(other.featherAlpha)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + maskedPixelCount
        result = 31 * result + nativeMask.contentHashCode()
        result = 31 * result + featherAlpha.contentHashCode()
        return result
    }
}

/**
 * Full pure-Kotlin plan computed before calling native OpenCV inpainting.
 */
data class InpaintPlan(
    val clamped: ClampedInpaintBox,
    val roiRect: CropRect,
    val localBox: InpaintBox,
    val radius: Double,
    val roiTruncated: Boolean,
    val warnings: List<InpaintWarning>
)

/**
 * Pure Kotlin (JVM-testable) geometry, clamping, EXIF coordinate mapping, tight feathered
 * elliptical mask builder, radius scaling, warning evaluation, and bit-exact blending for
 * ROI-only OpenCV inpainting.
 */
object InpaintGeometry {

    const val MIN_ROI_SIZE = 64
    const val MAX_ROI_SIZE = 512

    const val LARGE_AREA_SIDE_FRACTION = 0.15f
    const val TINY_BOX_MIN_SIDE_PX = 6
    const val TINY_BOX_MIN_AREA_PX = 36L
    const val MOSTLY_OUTSIDE_MIN_OVERLAP = 0.50f

    const val ELLIPSE_INSET = 0.94f
    const val MIN_RADIUS = 3.0
    const val MAX_RADIUS = 12.0
    const val RADIUS_BOX_FRACTION = 0.12

    // Standard EXIF orientation tag values matching android.media.ExifInterface constants.
    const val EXIF_NORMAL = 1
    const val EXIF_FLIP_HORIZONTAL = 2
    const val EXIF_ROTATE_180 = 3
    const val EXIF_FLIP_VERTICAL = 4
    const val EXIF_TRANSPOSE = 5
    const val EXIF_ROTATE_90 = 6
    const val EXIF_TRANSVERSE = 7
    const val EXIF_ROTATE_270 = 8

    /**
     * Normalizes corner order and clamps [raw] into `[0, imageWidth) x [0, imageHeight)`.
     */
    fun clampBox(
        raw: InpaintBox,
        imageWidth: Int,
        imageHeight: Int
    ): ClampedInpaintBox {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive." }
        val normalized = InpaintBox(
            x1 = min(raw.x1, raw.x2),
            y1 = min(raw.y1, raw.y2),
            x2 = max(raw.x1, raw.x2),
            y2 = max(raw.y1, raw.y2)
        )
        val cx1 = normalized.x1.coerceIn(0, imageWidth)
        val cy1 = normalized.y1.coerceIn(0, imageHeight)
        val cx2 = normalized.x2.coerceIn(0, imageWidth)
        val cy2 = normalized.y2.coerceIn(0, imageHeight)
        val clamped = InpaintBox(cx1, cy1, cx2, cy2)
        val rawArea = normalized.area
        val overlap = if (rawArea > 0L) (clamped.area.toFloat() / rawArea.toFloat()).coerceIn(0f, 1f) else 0f
        val completelyOutside = clamped.isEmpty
        return ClampedInpaintBox(
            rawBox = normalized,
            clampedBox = clamped,
            overlapFraction = overlap,
            isMostlyOutside = completelyOutside || overlap < MOSTLY_OUTSIDE_MIN_OVERLAP,
            isCompletelyOutside = completelyOutside
        )
    }

    /**
     * Computes a padded ROI (~1x box size on each side, clamped to `[MIN_ROI_SIZE, MAX_ROI_SIZE]`
     * and within image bounds, shifting inward near image edges to retain maximum context).
     */
    fun computeRoiRect(
        clampedBox: InpaintBox,
        imageWidth: Int,
        imageHeight: Int
    ): Pair<CropRect, Boolean> {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive." }
        val targetW = (clampedBox.width * 3).coerceIn(MIN_ROI_SIZE, MAX_ROI_SIZE).coerceAtMost(imageWidth)
        val targetH = (clampedBox.height * 3).coerceIn(MIN_ROI_SIZE, MAX_ROI_SIZE).coerceAtMost(imageHeight)
        val truncated = clampedBox.width > MAX_ROI_SIZE || clampedBox.height > MAX_ROI_SIZE

        val centerX = (clampedBox.x1 + clampedBox.x2) / 2
        val centerY = (clampedBox.y1 + clampedBox.y2) / 2

        val maxLeft = (imageWidth - targetW).coerceAtLeast(0)
        val maxTop = (imageHeight - targetH).coerceAtLeast(0)
        val left = (centerX - targetW / 2).coerceIn(0, maxLeft)
        val top = (centerY - targetH / 2).coerceIn(0, maxTop)

        return CropRect(left = left, top = top, width = targetW, height = targetH) to truncated
    }

    /**
     * Scales TELEA inpainting radius proportionally to the smaller box dimension (`[3.0, 12.0]`).
     */
    fun computeInpaintRadius(box: InpaintBox): Double {
        val minSide = min(box.width, box.height).toDouble()
        return (minSide * RADIUS_BOX_FRACTION).coerceIn(MIN_RADIUS, MAX_RADIUS)
    }

    /**
     * Computes full clamping, ROI, radius, and warning plan for [rawBox] in displayed image space.
     */
    fun plan(
        rawBox: InpaintBox,
        imageWidth: Int,
        imageHeight: Int
    ): InpaintPlan {
        val clamped = clampBox(rawBox, imageWidth, imageHeight)
        if (clamped.isCompletelyOutside) {
            return InpaintPlan(
                clamped = clamped,
                roiRect = CropRect(0, 0, 0, 0),
                localBox = InpaintBox(0, 0, 0, 0),
                radius = MIN_RADIUS,
                roiTruncated = false,
                warnings = listOf(
                    InpaintWarning(
                        code = InpaintWarningCode.BOX_MOSTLY_OUTSIDE,
                        message = "Selected box is outside the image; preview shows the original unchanged image."
                    )
                )
            )
        }

        val (roiRect, roiTruncated) = computeRoiRect(clamped.clampedBox, imageWidth, imageHeight)
        val localBox = InpaintBox(
            x1 = (clamped.clampedBox.x1 - roiRect.left).coerceIn(0, roiRect.width),
            y1 = (clamped.clampedBox.y1 - roiRect.top).coerceIn(0, roiRect.height),
            x2 = (clamped.clampedBox.x2 - roiRect.left).coerceIn(0, roiRect.width),
            y2 = (clamped.clampedBox.y2 - roiRect.top).coerceIn(0, roiRect.height)
        )
        val radius = computeInpaintRadius(clamped.clampedBox)
        val warnings = buildWarnings(clamped, imageWidth, imageHeight, roiTruncated)
        return InpaintPlan(
            clamped = clamped,
            roiRect = roiRect,
            localBox = localBox,
            radius = radius,
            roiTruncated = roiTruncated,
            warnings = warnings
        )
    }

    /**
     * Evaluates user-facing warnings for box size and bounds.
     */
    fun buildWarnings(
        clamped: ClampedInpaintBox,
        imageWidth: Int,
        imageHeight: Int,
        roiTruncated: Boolean = false
    ): List<InpaintWarning> = buildList {
        if (clamped.isMostlyOutside) {
            val pct = (clamped.overlapFraction * 100f).roundToInt()
            add(
                InpaintWarning(
                    code = InpaintWarningCode.BOX_MOSTLY_OUTSIDE,
                    message = "Box is mostly outside the image (only $pct% overlaps the photo)."
                )
            )
        }
        val b = clamped.clampedBox
        if (!b.isEmpty && (min(b.width, b.height) < TINY_BOX_MIN_SIDE_PX || b.area < TINY_BOX_MIN_AREA_PX)) {
            add(
                InpaintWarning(
                    code = InpaintWarningCode.TINY_BOX,
                    message = "Selected box is very small (${b.width}x${b.height} px); draw slightly around the blemish if needed."
                )
            )
        }
        if (b.width > imageWidth * LARGE_AREA_SIDE_FRACTION || b.height > imageHeight * LARGE_AREA_SIDE_FRACTION) {
            add(
                InpaintWarning(
                    code = InpaintWarningCode.LARGE_AREA,
                    message = "Selected area is large (>15% of image side); large areas look blurry after inpainting."
                )
            )
        }
        if (roiTruncated) {
            add(
                InpaintWarning(
                    code = InpaintWarningCode.ROI_TRUNCATED,
                    message = "Box exceeds ${MAX_ROI_SIZE} px ROI limit; only the central ${MAX_ROI_SIZE} px region was processed."
                )
            )
        }
    }

    /**
     * Builds a tight elliptical mask strictly inside [localBox] (never fills the rectangle corners)
     * plus matching feather blend weights guaranteed to be `0f` wherever `nativeMask == 0`.
     */
    fun buildEllipticalFeatheredMask(
        roiWidth: Int,
        roiHeight: Int,
        localBox: InpaintBox
    ): EllipticalInpaintMask {
        val total = roiWidth * roiHeight
        val nativeMask = ByteArray(total)
        val featherAlpha = FloatArray(total)
        if (localBox.isEmpty) {
            return EllipticalInpaintMask(roiWidth, roiHeight, nativeMask, featherAlpha, 0)
        }

        val cx = localBox.x1 + localBox.width / 2f
        val cy = localBox.y1 + localBox.height / 2f
        val rx = max(1f, (localBox.width * ELLIPSE_INSET) / 2f)
        val ry = max(1f, (localBox.height * ELLIPSE_INSET) / 2f)
        val minSemi = min(rx, ry)
        // Smooth edge ramp of ~2..5 px scaled to ellipse size.
        val featherPx = (minSemi * 0.25f).coerceIn(1.5f, 5f)
        val innerDist = (1f - featherPx / minSemi).coerceIn(0.45f, 0.88f)

        var count = 0
        for (y in localBox.y1 until localBox.y2) {
            val rowOffset = y * roiWidth
            val dy = (y + 0.5f - cy) / ry
            for (x in localBox.x1 until localBox.x2) {
                val dx = (x + 0.5f - cx) / rx
                val dist = hypot(dx, dy)
                if (dist <= 1.0f) {
                    val idx = rowOffset + x
                    nativeMask[idx] = 255.toByte()
                    count++
                    featherAlpha[idx] = if (dist <= innerDist) {
                        1f
                    } else {
                        val t = ((1f - dist) / (1f - innerDist)).coerceIn(0f, 1f)
                        // Smoothstep feathering for seamless transitions.
                        t * t * (3f - 2f * t)
                    }
                }
            }
        }
        return EllipticalInpaintMask(
            width = roiWidth,
            height = roiHeight,
            nativeMask = nativeMask,
            featherAlpha = featherAlpha,
            maskedPixelCount = count
        )
    }

    /**
     * Blends [inpaintedArgb] back onto [originalArgb] using [featherAlpha].
     * Pixels where `featherAlpha <= 0f` are never modified — guaranteed bit-identical!
     */
    fun blendInpaintedRoi(
        originalArgb: IntArray,
        inpaintedArgb: IntArray,
        featherAlpha: FloatArray
    ): IntArray {
        val count = originalArgb.size
        require(inpaintedArgb.size >= count && featherAlpha.size >= count) {
            "Mismatched ROI buffer sizes."
        }
        val out = originalArgb.copyOf()
        for (i in 0 until count) {
            val a = featherAlpha[i]
            if (a <= 0f) continue // Bit-identical outside the mask.
            val orig = originalArgb[i]
            if (a >= 1f) {
                out[i] = (orig and 0xFF000000.toInt()) or (inpaintedArgb[i] and 0x00FFFFFF)
                continue
            }
            val inp = inpaintedArgb[i]
            val inv = 1f - a
            val r = (((orig ushr 16) and 0xFF) * inv + ((inp ushr 16) and 0xFF) * a).roundToInt().coerceIn(0, 255)
            val g = (((orig ushr 8) and 0xFF) * inv + ((inp ushr 8) and 0xFF) * a).roundToInt().coerceIn(0, 255)
            val b = ((orig and 0xFF) * inv + (inp and 0xFF) * a).roundToInt().coerceIn(0, 255)
            out[i] = (orig and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    /**
     * Maps a box from displayed (post-EXIF upright) coordinates into raw encoded sensor coordinates.
     * Supports all 8 standard EXIF orientations (`1..8`).
     */
    fun mapDisplayedBoxToRaw(
        displayedBox: InpaintBox,
        displayedWidth: Int,
        displayedHeight: Int,
        exifOrientation: Int
    ): InpaintBox {
        // Transform the two opposite pixel corners inclusively, then convert back to exclusive bounds.
        val p1 = mapDisplayedPointToRaw(displayedBox.x1, displayedBox.y1, displayedWidth, displayedHeight, exifOrientation)
        val p2 = mapDisplayedPointToRaw(
            (displayedBox.x2 - 1).coerceAtLeast(displayedBox.x1),
            (displayedBox.y2 - 1).coerceAtLeast(displayedBox.y1),
            displayedWidth,
            displayedHeight,
            exifOrientation
        )
        return InpaintBox(
            x1 = min(p1.first, p2.first),
            y1 = min(p1.second, p2.second),
            x2 = max(p1.first, p2.first) + 1,
            y2 = max(p1.second, p2.second) + 1
        )
    }

    /**
     * Maps a box from raw encoded sensor coordinates into displayed (post-EXIF upright) coordinates.
     */
    fun mapRawBoxToDisplayed(
        rawBox: InpaintBox,
        rawWidth: Int,
        rawHeight: Int,
        exifOrientation: Int
    ): InpaintBox {
        val p1 = mapRawPointToDisplayed(rawBox.x1, rawBox.y1, rawWidth, rawHeight, exifOrientation)
        val p2 = mapRawPointToDisplayed(
            (rawBox.x2 - 1).coerceAtLeast(rawBox.x1),
            (rawBox.y2 - 1).coerceAtLeast(rawBox.y1),
            rawWidth,
            rawHeight,
            exifOrientation
        )
        return InpaintBox(
            x1 = min(p1.first, p2.first),
            y1 = min(p1.second, p2.second),
            x2 = max(p1.first, p2.first) + 1,
            y2 = max(p1.second, p2.second) + 1
        )
    }

    private fun mapDisplayedPointToRaw(
        dx: Int,
        dy: Int,
        dw: Int,
        dh: Int,
        orientation: Int
    ): Pair<Int, Int> = when (orientation) {
        EXIF_FLIP_HORIZONTAL -> (dw - 1 - dx) to dy
        EXIF_ROTATE_180 -> (dw - 1 - dx) to (dh - 1 - dy)
        EXIF_FLIP_VERTICAL -> dx to (dh - 1 - dy)
        EXIF_TRANSPOSE -> dy to dx
        EXIF_ROTATE_90 -> dy to (dw - 1 - dx)
        EXIF_TRANSVERSE -> (dh - 1 - dy) to (dw - 1 - dx)
        EXIF_ROTATE_270 -> (dh - 1 - dy) to dx
        else -> dx to dy
    }

    private fun mapRawPointToDisplayed(
        rx: Int,
        ry: Int,
        rw: Int,
        rh: Int,
        orientation: Int
    ): Pair<Int, Int> = when (orientation) {
        EXIF_FLIP_HORIZONTAL -> (rw - 1 - rx) to ry
        EXIF_ROTATE_180 -> (rw - 1 - rx) to (rh - 1 - ry)
        EXIF_FLIP_VERTICAL -> rx to (rh - 1 - ry)
        EXIF_TRANSPOSE -> ry to rx
        EXIF_ROTATE_90 -> (rh - 1 - ry) to rx
        EXIF_TRANSVERSE -> (rh - 1 - ry) to (rw - 1 - rx)
        EXIF_ROTATE_270 -> ry to (rw - 1 - rx)
        else -> rx to ry
    }
}
