package io.github.premkumar4701.dailytool.engine.image

import io.github.premkumar4701.dailytool.engine.image.model.GarmentWarning
import io.github.premkumar4701.dailytool.engine.image.model.GarmentWarningCode
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Compact feathered clothing mask extracted from segmentation class probabilities.
 */
data class ClothesMaskResult(
    val featheredMask: FloatArray,
    val width: Int,
    val height: Int,
    val clothesPixelCount: Int,
    val coverageFraction: Float,
    val meanConfidence: Float,
    val keptRegionCount: Int,
    val rawRegionCount: Int,
    val removedSpeckPixels: Int,
    val hasClothes: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ClothesMaskResult) return false
        return width == other.width &&
            height == other.height &&
            clothesPixelCount == other.clothesPixelCount &&
            coverageFraction == other.coverageFraction &&
            meanConfidence == other.meanConfidence &&
            keptRegionCount == other.keptRegionCount &&
            rawRegionCount == other.rawRegionCount &&
            removedSpeckPixels == other.removedSpeckPixels &&
            hasClothes == other.hasClothes &&
            featheredMask.contentEquals(other.featheredMask)
    }

    override fun hashCode(): Int {
        var result = featheredMask.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + clothesPixelCount
        result = 31 * result + coverageFraction.hashCode()
        result = 31 * result + meanConfidence.hashCode()
        result = 31 * result + keptRegionCount
        result = 31 * result + rawRegionCount
        result = 31 * result + removedSpeckPixels
        result = 31 * result + hasClothes.hashCode()
        return result
    }
}

/**
 * Perceptual Oklab color coordinates (`L` in `[0, 1]`, `a`/`b` chromaticity).
 */
data class OklabColor(
    val l: Float,
    val a: Float,
    val b: Float
) {
    val chroma: Float
        get() = hypot(a, b)
}

/**
 * Pure Kotlin (JVM-testable) garment segmentation cleanup, edge feathering,
 * perceptual Oklab recoloring (with achromatic white/black/grey handling), and
 * strip-based pixel processing.
 */
object GarmentRecolorEngine {

    const val CLOTHES_MIN_THRESHOLD = 0.25f
    const val CLOTHES_FULL_THRESHOLD = 0.80f
    const val SKIN_PROTECT_THRESHOLD = 0.25f
    const val HAIR_PROTECT_THRESHOLD = 0.30f
    const val BG_PROTECT_THRESHOLD = 0.50f

    const val MIN_SECONDARY_CLOTHES_RATIO = 0.15f
    const val TINY_CLOTHES_FRACTION = 0.04f
    const val LOW_CONFIDENCE_THRESHOLD = 0.65f

    const val DEFAULT_STRIP_HEIGHT = 128

    /** Below this Oklab chroma, a source pixel is treated as achromatic (white/black/grey). */
    private const val ACHROMATIC_SOURCE_CHROMA = 0.055f

    /** Below this Oklab chroma, a target color is treated as achromatic (white/black/grey). */
    private const val ACHROMATIC_TARGET_CHROMA = 0.020f

    /**
     * Additive mean-anchored lightness shift factor in Oklab (`[0.6, 0.8]` range).
     * Shifting by `s * (targetL - meanGarmentL)` keeps local fabric shading (`dL`) intact while
     * pulling the garment's overall brightness squarely toward the target color.
     */
    const val LIGHTNESS_SHIFT_STRENGTH = 0.80f
    private const val ACHROMATIC_TARGET_LIGHTNESS_SHIFT_STRENGTH = 0.85f
    private const val MIN_OUTPUT_L = 0.02f
    private const val MAX_OUTPUT_L = 0.98f

    private val SRGB_TO_LINEAR = FloatArray(256) { i ->
        val c = i / 255.0
        if (c <= 0.04045) (c / 12.92).toFloat() else ((c + 0.055) / 1.055).pow(2.4).toFloat()
    }

    private const val LINEAR_LUT_MAX = 4095
    private val LINEAR_TO_SRGB = ByteArray(LINEAR_LUT_MAX + 1) { i ->
        val c = i.toDouble() / LINEAR_LUT_MAX
        val srgb = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
        (srgb.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255).toByte()
    }

    /**
     * Extracts a feathered clothing alpha mask from 6-class softmax confidences:
     * - Restricts to the largest connected foreground person region.
     * - Hard-excludes face skin, body skin (neck/arms/hands), hair, and background.
     * - Keeps the largest clothes region plus any substantial secondary region (`>= 15%`)
     *   attached to the same person (removing tiny stray specks).
     * - Applies a 1-pass separable Gaussian-like feather (`[0.25, 0.5, 0.25]`) while
     *   re-enforcing strict zero weight on protected skin/hair/background pixels.
     */
    fun buildClothesMask(
        maskWidth: Int,
        maskHeight: Int,
        classConfidences: FloatArray,
        classCount: Int = AlphaMaskBuilder.MODEL_NUM_CLASSES,
        bgClassIndex: Int = SegmentationClass.BACKGROUND.index,
        hairClassIndex: Int = SegmentationClass.HAIR.index,
        bodySkinClassIndex: Int = SegmentationClass.BODY_SKIN.index,
        faceSkinClassIndex: Int = SegmentationClass.FACE_SKIN.index,
        clothesClassIndex: Int = SegmentationClass.CLOTHES.index
    ): ClothesMaskResult {
        require(maskWidth > 0 && maskHeight > 0) { "Mask dimensions must be positive." }
        val totalPixels = maskWidth * maskHeight
        require(classConfidences.size >= totalPixels * classCount) {
            "classConfidences size ${classConfidences.size} < expected ${totalPixels * classCount}"
        }

        val person = HeadAwareCropper.filterLargestForegroundComponent(
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            classConfidences = classConfidences,
            classCount = classCount,
            bgClassIndex = bgClassIndex,
            faceClassIndex = faceSkinClassIndex
        )

        val protected = BooleanArray(totalPixels)
        val rawClothes = FloatArray(totalPixels)

        for (i in 0 until totalPixels) {
            val base = i * classCount
            val bg = classConfidences[base + bgClassIndex].coerceIn(0f, 1f)
            val hair = classConfidences[base + hairClassIndex].coerceIn(0f, 1f)
            val bodySkin = classConfidences[base + bodySkinClassIndex].coerceIn(0f, 1f)
            val faceSkin = classConfidences[base + faceSkinClassIndex].coerceIn(0f, 1f)
            val clothes = classConfidences[base + clothesClassIndex].coerceIn(0f, 1f)

            val isProtected = bg > BG_PROTECT_THRESHOLD ||
                hair >= HAIR_PROTECT_THRESHOLD ||
                bodySkin >= SKIN_PROTECT_THRESHOLD ||
                faceSkin >= SKIN_PROTECT_THRESHOLD
            protected[i] = isProtected

            if (!person.keepMask[i] || isProtected || clothes < CLOTHES_MIN_THRESHOLD) {
                rawClothes[i] = 0f
                continue
            }

            val ramp = ((clothes - CLOTHES_MIN_THRESHOLD) / (CLOTHES_FULL_THRESHOLD - CLOTHES_MIN_THRESHOLD))
                .coerceIn(0f, 1f)
            rawClothes[i] = ramp
        }

        // Connected components on active raw clothes pixels to keep only largest region(s).
        val labels = IntArray(totalPixels)
        val queue = IntArray(totalPixels)
        val regionAreas = ArrayList<Int>()
        regionAreas.add(0) // 1-indexed labels

        var currentLabel = 0
        var maxArea = 0
        var totalActive = 0

        for (start in 0 until totalPixels) {
            if (labels[start] != 0 || rawClothes[start] <= 0f) continue
            currentLabel++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = currentLabel
            var area = 0

            while (head < tail) {
                val idx = queue[head++]
                area++
                val x = idx % maskWidth
                val y = idx / maskWidth
                if (x > 0) {
                    val n = idx - 1
                    if (labels[n] == 0 && rawClothes[n] > 0f) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (x + 1 < maskWidth) {
                    val n = idx + 1
                    if (labels[n] == 0 && rawClothes[n] > 0f) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - maskWidth
                    if (labels[n] == 0 && rawClothes[n] > 0f) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y + 1 < maskHeight) {
                    val n = idx + maskWidth
                    if (labels[n] == 0 && rawClothes[n] > 0f) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
            }
            regionAreas.add(area)
            totalActive += area
            if (area > maxArea) maxArea = area
        }

        val minKeepArea = max(1, (maxArea * MIN_SECONDARY_CLOTHES_RATIO).roundToInt())
        val keepLabel = BooleanArray(currentLabel + 1)
        var keptRegionCount = 0
        var keptActive = 0
        for (lbl in 1..currentLabel) {
            val area = regionAreas[lbl]
            if (area == maxArea || (maxArea > 0 && area >= minKeepArea)) {
                keepLabel[lbl] = true
                keptRegionCount++
                keptActive += area
            }
        }

        val keptRaw = FloatArray(totalPixels)
        var confSum = 0.0
        var solidPixels = 0
        for (i in 0 until totalPixels) {
            val lbl = labels[i]
            if (lbl != 0 && keepLabel[lbl]) {
                keptRaw[i] = rawClothes[i]
                confSum += classConfidences[i * classCount + clothesClassIndex].toDouble()
                if (rawClothes[i] >= 0.45f) solidPixels++
            }
        }

        val feathered = featherMask(keptRaw, maskWidth, maskHeight, protected)
        val minClothesPixels = max(4, (totalPixels * 0.0005f).toInt())
        val hasClothes = solidPixels >= minClothesPixels && keptActive > 0
        val coverage = solidPixels.toFloat() / totalPixels.toFloat()
        val meanConf = if (keptActive > 0) (confSum / keptActive.toDouble()).toFloat() else 0f

        return ClothesMaskResult(
            featheredMask = feathered,
            width = maskWidth,
            height = maskHeight,
            clothesPixelCount = solidPixels,
            coverageFraction = coverage,
            meanConfidence = meanConf,
            keptRegionCount = if (hasClothes) keptRegionCount else 0,
            rawRegionCount = currentLabel,
            removedSpeckPixels = (totalActive - keptActive).coerceAtLeast(0),
            hasClothes = hasClothes
        )
    }

    /**
     * Separable 3-tap `[0.25, 0.5, 0.25]` feathering pass that strictly preserves `0f` on
     * [protected] pixels (face, neck, hands, hair, background) so color never bleeds into skin.
     */
    fun featherMask(
        srcMask: FloatArray,
        width: Int,
        height: Int,
        protected: BooleanArray
    ): FloatArray {
        val temp = FloatArray(width * height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val left = if (x > 0) srcMask[row + x - 1] else 0f
                val center = srcMask[row + x]
                val right = if (x + 1 < width) srcMask[row + x + 1] else 0f
                temp[row + x] = 0.25f * left + 0.5f * center + 0.25f * right
            }
        }
        val dst = FloatArray(width * height)
        for (y in 0 until height) {
            val row = y * width
            val prevRow = (y - 1) * width
            val nextRow = (y + 1) * width
            for (x in 0 until width) {
                val idx = row + x
                if (protected[idx]) {
                    dst[idx] = 0f
                    continue
                }
                val up = if (y > 0) temp[prevRow + x] else 0f
                val center = temp[idx]
                val down = if (y + 1 < height) temp[nextRow + x] else 0f
                dst[idx] = (0.25f * up + 0.5f * center + 0.25f * down).coerceIn(0f, 1f)
            }
        }
        return dst
    }

    /**
     * Builds honest user-facing warnings from [mask].
     */
    fun buildWarnings(mask: ClothesMaskResult): List<GarmentWarning> = buildList {
        if (!mask.hasClothes) {
            add(
                GarmentWarning(
                    code = GarmentWarningCode.NO_CLOTHES_FOUND,
                    message = "No clothes detected in photo; preview shows the original unchanged image."
                )
            )
            return@buildList
        }
        add(
            GarmentWarning(
                code = GarmentWarningCode.ALL_VISIBLE_CLOTHING_RECOLORED,
                message = "All visible clothing was recolored (the model has one class for all clothes, so it cannot separate a shirt from a jacket or pants)."
            )
        )
        if (mask.coverageFraction < TINY_CLOTHES_FRACTION) {
            add(
                GarmentWarning(
                    code = GarmentWarningCode.TINY_CLOTHES_AREA,
                    message = "Visible clothing area is very small (${(mask.coverageFraction * 100f).roundToInt()}% of photo)."
                )
            )
        }
        if (mask.meanConfidence < LOW_CONFIDENCE_THRESHOLD) {
            add(
                GarmentWarning(
                    code = GarmentWarningCode.LOW_MASK_CONFIDENCE,
                    message = "Clothes mask confidence is low (${(mask.meanConfidence * 100f).roundToInt()}%); edges may need manual review."
                )
            )
        }
    }

    /**
     * Converts an ARGB_8888 pixel to perceptual [OklabColor].
     */
    fun rgbToOklab(argb: Int): OklabColor {
        val rl = SRGB_TO_LINEAR[(argb ushr 16) and 0xFF]
        val gl = SRGB_TO_LINEAR[(argb ushr 8) and 0xFF]
        val bl = SRGB_TO_LINEAR[argb and 0xFF]

        val l = cbrt((0.4122214708f * rl + 0.5363325363f * gl + 0.0514459929f * bl).coerceAtLeast(0f))
        val m = cbrt((0.2119034982f * rl + 0.6806995451f * gl + 0.1073969566f * bl).coerceAtLeast(0f))
        val s = cbrt((0.0883024619f * rl + 0.2817188376f * gl + 0.6299787005f * bl).coerceAtLeast(0f))

        return OklabColor(
            l = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s,
            a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s,
            b = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
        )
    }

    /**
     * Converts [OklabColor] back to packed ARGB_8888 (preserving [alpha]) with chroma gamut mapping
     * so out-of-gamut blues/reds never shift hue toward purple or orange.
     */
    fun oklabToArgb(l: Float, a: Float, b: Float, alpha: Int = 255): Int {
        var ca = a
        var cb = b
        if (!isOklabInGamut(l, ca, cb)) {
            var lo = 0f
            var hi = 1f
            repeat(8) {
                val mid = (lo + hi) * 0.5f
                if (isOklabInGamut(l, ca * mid, cb * mid)) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            ca *= lo
            cb *= lo
        }
        val l_ = l + 0.3963377774f * ca + 0.2158037573f * cb
        val m_ = l - 0.1055613458f * ca - 0.0638541728f * cb
        val s_ = l - 0.0894841775f * ca - 1.2914855480f * cb
        val lc = l_ * l_ * l_
        val mc = m_ * m_ * m_
        val sc = s_ * s_ * s_
        val rl = 4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
        val gl = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
        val bl = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc
        val r = linearToSrgbByte(rl)
        val g = linearToSrgbByte(gl)
        val blByte = linearToSrgbByte(bl)
        return ((alpha and 0xFF) shl 24) or (r shl 16) or (g shl 8) or blByte
    }

    /**
     * Computes the mask-weighted mean Oklab lightness `L` over garment pixels inside one strip,
     * returning `(weightedSumL, totalWeight)` so callers can accumulate across strips with bounded RAM.
     */
    fun accumulateGarmentLightnessStrip(
        stripPixels: IntArray,
        width: Int,
        startY: Int,
        stripHeight: Int,
        sourceHeight: Int,
        mask: FloatArray,
        maskWidth: Int,
        maskHeight: Int,
        stride: Int = 1
    ): Pair<Double, Double> {
        val step = stride.coerceAtLeast(1)
        var sumL = 0.0
        var sumW = 0.0
        for (localY in 0 until stripHeight step step) {
            val srcY = startY + localY
            val rowOffset = localY * width
            for (x in 0 until width step step) {
                val w = sampleMaskBilinear(mask, maskWidth, maskHeight, x, srcY, width, sourceHeight)
                if (w >= 0.45f) {
                    val l = rgbToOklab(stripPixels[rowOffset + x]).l.toDouble()
                    sumL += l * w
                    sumW += w
                }
            }
        }
        return sumL to sumW
    }

    /**
     * Convenience helper computing mask-weighted mean garment Oklab lightness over a full pixel buffer.
     */
    fun computeMeanGarmentLightness(
        pixels: IntArray,
        width: Int,
        height: Int,
        mask: FloatArray,
        maskWidth: Int,
        maskHeight: Int
    ): Float {
        val (sumL, sumW) = accumulateGarmentLightnessStrip(
            stripPixels = pixels,
            width = width,
            startY = 0,
            stripHeight = height,
            sourceHeight = height,
            mask = mask,
            maskWidth = maskWidth,
            maskHeight = maskHeight
        )
        return if (sumW > 0.0) (sumL / sumW).toFloat() else 0.5f
    }

    /**
     * Recolors a single ARGB pixel toward [targetLab] weighted by [maskAlpha] (`0f..1f`).
     *
     * Uses a mean-anchored additive Oklab lightness shift:
     * `newL = (srcL + s * (targetL - meanGarmentL)).coerceIn(0.02, 0.98)`
     * so wrinkles, folds, and seams retain ~100% of their original contrast while shifting the
     * garment's overall lightness cleanly toward [targetLab.l].
     * Preserves the existing chroma gamut mapping and achromatic colorize blend.
     */
    fun recolorPixel(
        srcArgb: Int,
        targetLab: OklabColor,
        maskAlpha: Float,
        meanGarmentL: Float = rgbToOklab(srcArgb).l
    ): Int {
        val alpha = maskAlpha.coerceIn(0f, 1f)
        if (alpha <= 0.001f) return srcArgb

        val src = rgbToOklab(srcArgb)
        val srcChroma = src.chroma
        val tgtChroma = targetLab.chroma

        val achromaticFactor = (1f - srcChroma / ACHROMATIC_SOURCE_CHROMA).coerceIn(0f, 1f)
        val s = if (tgtChroma >= ACHROMATIC_TARGET_CHROMA) {
            LIGHTNESS_SHIFT_STRENGTH
        } else {
            ACHROMATIC_TARGET_LIGHTNESS_SHIFT_STRENGTH
        }
        val outL = (src.l + s * (targetLab.l - meanGarmentL)).coerceIn(MIN_OUTPUT_L, MAX_OUTPUT_L)

        val outA: Float
        val outB: Float
        if (tgtChroma < ACHROMATIC_TARGET_CHROMA) {
            outA = src.a * 0.10f + targetLab.a * 0.90f
            outB = src.b * 0.10f + targetLab.b * 0.90f
        } else {
            val darkEnv = ((outL + 0.08f) / 0.30f).coerceIn(0.55f, 1f)
            val brightEnv = ((1.08f - outL) / 0.30f).coerceIn(0.55f, 1f)
            val env = min(darkEnv, brightEnv)
            val cBlend = (0.94f - 0.08f * achromaticFactor) * env
            outA = src.a * (1f - cBlend) + targetLab.a * cBlend
            outB = src.b * (1f - cBlend) + targetLab.b * cBlend
        }

        val srcAlpha = (srcArgb ushr 24) and 0xFF
        val recoloredArgb = oklabToArgb(outL, outA, outB, srcAlpha)
        if (alpha >= 0.999f) return recoloredArgb

        val inv = 1f - alpha
        val sr = (srcArgb ushr 16) and 0xFF
        val sg = (srcArgb ushr 8) and 0xFF
        val sb = srcArgb and 0xFF
        val rr = (recoloredArgb ushr 16) and 0xFF
        val rg = (recoloredArgb ushr 8) and 0xFF
        val rb = recoloredArgb and 0xFF
        val r = (sr * inv + rr * alpha).roundToInt().coerceIn(0, 255)
        val g = (sg * inv + rg * alpha).roundToInt().coerceIn(0, 255)
        val b = (sb * inv + rb * alpha).roundToInt().coerceIn(0, 255)
        return (srcAlpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Bilinearly samples [mask] (`maskW x maskH`) at normalized source coordinates `(x, y)` in `[srcW x srcH]`.
     */
    fun sampleMaskBilinear(
        mask: FloatArray,
        maskW: Int,
        maskH: Int,
        srcX: Int,
        srcY: Int,
        srcW: Int,
        srcH: Int
    ): Float {
        val fx = (((srcX + 0.5f) * maskW) / srcW - 0.5f).coerceIn(0f, (maskW - 1).toFloat())
        val fy = (((srcY + 0.5f) * maskH) / srcH - 0.5f).coerceIn(0f, (maskH - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = (x0 + 1).coerceAtMost(maskW - 1)
        val y1 = (y0 + 1).coerceAtMost(maskH - 1)
        val tx = fx - x0
        val ty = fy - y0

        val v00 = mask[y0 * maskW + x0]
        val v10 = mask[y0 * maskW + x1]
        val v01 = mask[y1 * maskW + x0]
        val v11 = mask[y1 * maskW + x1]
        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return top + (bottom - top) * ty
    }

    /**
     * Recolors a horizontal strip `[startY, startY + stripHeight)` in place inside [stripPixels].
     * Because the operation is purely per-pixel, strip processing is bit-for-bit identical to
     * whole-image processing while keeping working memory bounded.
     */
    fun recolorStripInPlace(
        stripPixels: IntArray,
        width: Int,
        startY: Int,
        stripHeight: Int,
        sourceHeight: Int,
        mask: FloatArray,
        maskWidth: Int,
        maskHeight: Int,
        targetColorArgb: Int,
        meanGarmentL: Float = 0.5f
    ) {
        val targetLab = rgbToOklab(targetColorArgb)
        for (localY in 0 until stripHeight) {
            val srcY = startY + localY
            val rowOffset = localY * width
            for (x in 0 until width) {
                val alpha = sampleMaskBilinear(mask, maskWidth, maskHeight, x, srcY, width, sourceHeight)
                if (alpha > 0.001f) {
                    stripPixels[rowOffset + x] = recolorPixel(
                        srcArgb = stripPixels[rowOffset + x],
                        targetLab = targetLab,
                        maskAlpha = alpha,
                        meanGarmentL = meanGarmentL
                    )
                }
            }
        }
    }

    /**
     * Parses a `#RRGGBB` hex string (or `#RGB`) into packed ARGB_8888 without `android.graphics.Color`.
     */
    fun parseHexColor(hex: String): Int {
        val clean = hex.trim().removePrefix("#")
        val expanded = when (clean.length) {
            3 -> "${clean[0]}${clean[0]}${clean[1]}${clean[1]}${clean[2]}${clean[2]}"
            6 -> clean
            8 -> clean.substring(2)
            else -> error("Invalid hex color: '$hex'")
        }
        return (0xFF000000L or expanded.toLong(16)).toInt()
    }

    private fun isOklabInGamut(l: Float, a: Float, b: Float): Boolean {
        val l_ = l + 0.3963377774f * a + 0.2158037573f * b
        val m_ = l - 0.1055613458f * a - 0.0638541728f * b
        val s_ = l - 0.0894841775f * a - 1.2914855480f * b
        val lc = l_ * l_ * l_
        val mc = m_ * m_ * m_
        val sc = s_ * s_ * s_
        val rl = 4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
        val gl = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
        val bl = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc
        return rl in 0f..1f && gl in 0f..1f && bl in 0f..1f
    }

    private fun linearToSrgbByte(c: Float): Int {
        val clamped = c.coerceIn(0f, 1f)
        val idx = (clamped * LINEAR_LUT_MAX).roundToInt().coerceIn(0, LINEAR_LUT_MAX)
        return LINEAR_TO_SRGB[idx].toInt() and 0xFF
    }
}
