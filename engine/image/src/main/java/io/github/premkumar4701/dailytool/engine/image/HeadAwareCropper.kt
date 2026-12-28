package io.github.premkumar4701.dailytool.engine.image

import io.github.premkumar4701.dailytool.engine.image.model.HeadDetectionResult
import io.github.premkumar4701.dailytool.engine.image.model.HeadHeightRange
import io.github.premkumar4701.dailytool.engine.image.model.ImageQualityMetrics
import io.github.premkumar4701.dailytool.engine.image.model.PassportWarning
import io.github.premkumar4701.dailytool.engine.image.model.PassportWarningCode
import io.github.premkumar4701.dailytool.engine.image.model.PixelBox
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Connected-component summary of the foreground segmentation mask.
 * [keepMask] marks pixels belonging to the single largest foreground region.
 */
data class ForegroundComponentsResult(
    val keepMask: BooleanArray,
    val regionCount: Int,
    val largestArea: Int,
    val secondLargestArea: Int,
    val hasMultiplePeople: Boolean,
    val removedSpeckPixels: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ForegroundComponentsResult) return false
        return keepMask.contentEquals(other.keepMask) &&
            regionCount == other.regionCount &&
            largestArea == other.largestArea &&
            secondLargestArea == other.secondLargestArea &&
            hasMultiplePeople == other.hasMultiplePeople &&
            removedSpeckPixels == other.removedSpeckPixels
    }

    override fun hashCode(): Int {
        var result = keepMask.contentHashCode()
        result = 31 * result + regionCount
        result = 31 * result + largestArea
        result = 31 * result + secondLargestArea
        result = 31 * result + hasMultiplePeople.hashCode()
        result = 31 * result + removedSpeckPixels
        return result
    }
}

/**
 * Deterministic crop & pad plan in source and output coordinates.
 *
 * When [srcRect] extends outside `[0, srcW) x [0, srcH)`, [sampleRect] holds the clamped valid
 * intersection in source pixels and [destRect] holds where that slice lands in the output canvas;
 * the remaining border is filled with the preset background color.
 */
data class HeadAwareCropPlan(
    val srcRect: CropRect,
    val sampleRect: CropRect,
    val destRect: CropRect,
    val outputWidth: Int,
    val outputHeight: Int,
    val scaleFactor: Float,
    val wouldUpscaleFactor: Float,
    val upscaleClamped: Boolean,
    val measuredHeadFraction: Float,
    val wasPadded: Boolean,
    val usedFallbackCenterCrop: Boolean
)

/**
 * Combined pure-Kotlin analysis output produced before rendering the final passport image.
 */
data class HeadAwareAnalysis(
    val components: ForegroundComponentsResult,
    val headDetection: HeadDetectionResult,
    val cropPlan: HeadAwareCropPlan,
    val warnings: List<PassportWarning>
)

/**
 * Pure Kotlin (JVM-testable) foreground cleanup, head/face geometry extraction,
 * preset-driven crop-with-pad planning, and approximate quality/pose heuristics.
 */
object HeadAwareCropper {

    /** Matches the lower feather cutoff in [AlphaMaskBuilder.buildForegroundAlphaPixels]. */
    const val ALPHA_CUTOFF_FG_PROB = 0.15f

    /** Matches the coverage threshold (`alpha >= 128`) in [AlphaMaskBuilder.buildForegroundAlphaPixels]. */
    const val SOLID_FG_PROB = 0.50f

    const val FACE_SKIN_THRESHOLD = 0.40f
    const val HAIR_THRESHOLD = 0.35f

    const val MIN_FACE_HEIGHT_WARNING_FRACTION = 0.15f
    const val NOT_FRONTAL_ASYMMETRY_THRESHOLD = 0.18f
    const val NARROW_PROFILE_ASPECT_THRESHOLD = 0.45f

    const val SECOND_PERSON_MIN_IMAGE_FRACTION = 0.03f
    const val SECOND_PERSON_MIN_RATIO_TO_LARGEST = 0.15f

    const val MAX_UPSCALE_FACTOR = 2.0f

    /** Share of remaining vertical margin placed above the top of hair (rest is below chin). */
    const val HEADROOM_SHARE = 0.30f
    const val MIN_HEADROOM_FRACTION = 0.05f
    const val MAX_HEADROOM_FRACTION = 0.35f

    const val DARK_MEAN_LUMA_THRESHOLD = 55.0
    const val BLUR_LAPLACIAN_VAR_THRESHOLD = 45.0

    /**
     * Finds 4-connected foreground regions (`1 - bgProb > ALPHA_CUTOFF_FG_PROB`), keeps only the
     * largest component (by solid `fgProb >= SOLID_FG_PROB` pixel count, breaking ties by total
     * connected pixel count), and flags a second large region as [ForegroundComponentsResult.hasMultiplePeople].
     */
    fun filterLargestForegroundComponent(
        maskWidth: Int,
        maskHeight: Int,
        classConfidences: FloatArray,
        classCount: Int = AlphaMaskBuilder.MODEL_NUM_CLASSES,
        bgClassIndex: Int = SegmentationClass.BACKGROUND.index,
        faceClassIndex: Int = SegmentationClass.FACE_SKIN.index
    ): ForegroundComponentsResult {
        require(maskWidth > 0 && maskHeight > 0) { "Mask dimensions must be positive." }
        val totalPixels = maskWidth * maskHeight
        require(classConfidences.size >= totalPixels * classCount) {
            "classConfidences size ${classConfidences.size} < expected ${totalPixels * classCount}"
        }

        val labels = IntArray(totalPixels)
        val queue = IntArray(totalPixels)
        var currentLabel = 0
        var bestLabel = 0
        var bestSolidArea = 0
        var bestTotalArea = 0
        var bestHasFace = false
        var secondSolidArea = 0
        var secondHasFace = false
        var totalActivePixels = 0

        for (start in 0 until totalPixels) {
            if (labels[start] != 0) continue
            val fgStart = 1f - classConfidences[start * classCount + bgClassIndex].coerceIn(0f, 1f)
            if (fgStart <= ALPHA_CUTOFF_FG_PROB) continue

            currentLabel++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = currentLabel

            var solidArea = 0
            var totalArea = 0
            var facePixels = 0

            while (head < tail) {
                val idx = queue[head++]
                totalArea++
                val base = idx * classCount
                val fg = 1f - classConfidences[base + bgClassIndex].coerceIn(0f, 1f)
                if (fg >= SOLID_FG_PROB) {
                    solidArea++
                }
                if (faceClassIndex in 0 until classCount && classConfidences[base + faceClassIndex] >= FACE_SKIN_THRESHOLD) {
                    facePixels++
                }

                val x = idx % maskWidth
                val y = idx / maskWidth
                if (x > 0) {
                    val n = idx - 1
                    if (labels[n] == 0 && 1f - classConfidences[n * classCount + bgClassIndex].coerceIn(0f, 1f) > ALPHA_CUTOFF_FG_PROB) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (x + 1 < maskWidth) {
                    val n = idx + 1
                    if (labels[n] == 0 && 1f - classConfidences[n * classCount + bgClassIndex].coerceIn(0f, 1f) > ALPHA_CUTOFF_FG_PROB) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - maskWidth
                    if (labels[n] == 0 && 1f - classConfidences[n * classCount + bgClassIndex].coerceIn(0f, 1f) > ALPHA_CUTOFF_FG_PROB) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y + 1 < maskHeight) {
                    val n = idx + maskWidth
                    if (labels[n] == 0 && 1f - classConfidences[n * classCount + bgClassIndex].coerceIn(0f, 1f) > ALPHA_CUTOFF_FG_PROB) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
            }

            totalActivePixels += totalArea
            val thisHasFace = facePixels >= minFacePixelCount(totalPixels)
            val isBetter = solidArea > bestSolidArea || (solidArea == bestSolidArea && totalArea > bestTotalArea)
            if (isBetter) {
                secondSolidArea = bestSolidArea
                secondHasFace = bestHasFace
                bestLabel = currentLabel
                bestSolidArea = solidArea
                bestTotalArea = totalArea
                bestHasFace = thisHasFace
            } else if (solidArea > secondSolidArea) {
                secondSolidArea = solidArea
                secondHasFace = thisHasFace
            }
        }

        val keepMask = BooleanArray(totalPixels)
        var keptActivePixels = 0
        if (bestLabel != 0) {
            for (i in 0 until totalPixels) {
                if (labels[i] == bestLabel) {
                    keepMask[i] = true
                    keptActivePixels++
                }
            }
        }

        val minSecondArea = max(12, (totalPixels * SECOND_PERSON_MIN_IMAGE_FRACTION).toInt())
        val hasMultiplePeople = secondSolidArea >= minSecondArea && (
            secondSolidArea >= bestSolidArea * SECOND_PERSON_MIN_RATIO_TO_LARGEST || secondHasFace
            )

        return ForegroundComponentsResult(
            keepMask = keepMask,
            regionCount = currentLabel,
            largestArea = bestSolidArea,
            secondLargestArea = secondSolidArea,
            hasMultiplePeople = hasMultiplePeople,
            removedSpeckPixels = (totalActivePixels - keptActivePixels).coerceAtLeast(0)
        )
    }

    /**
     * Zeroes out alpha for any pixel not present in [keepMask] (removing stray background specks).
     */
    fun applyKeepMaskToAlphaPixels(
        alphaPixels: IntArray,
        keepMask: BooleanArray
    ): Int {
        val count = min(alphaPixels.size, keepMask.size)
        var zeroed = 0
        for (i in 0 until count) {
            if (!keepMask[i] && (alphaPixels[i] ushr 24) != 0) {
                alphaPixels[i] = 0
                zeroed++
            }
        }
        return zeroed
    }

    /**
     * Computes face box, head box (top of hair to chin), face center, size, and an approximate
     * left/right asymmetry score from `FACE_SKIN` and `HAIR` confidences inside [keepMask].
     */
    fun detectHead(
        maskWidth: Int,
        maskHeight: Int,
        classConfidences: FloatArray,
        keepMask: BooleanArray? = null,
        classCount: Int = AlphaMaskBuilder.MODEL_NUM_CLASSES,
        faceClassIndex: Int = SegmentationClass.FACE_SKIN.index,
        hairClassIndex: Int = SegmentationClass.HAIR.index
    ): HeadDetectionResult {
        require(maskWidth > 0 && maskHeight > 0) { "Mask dimensions must be positive." }
        val totalPixels = maskWidth * maskHeight
        require(classConfidences.size >= totalPixels * classCount) {
            "classConfidences size ${classConfidences.size} < expected ${totalPixels * classCount}"
        }

        val labels = IntArray(totalPixels)
        val queue = IntArray(totalPixels)
        var currentLabel = 0
        var bestLabel = 0
        var bestCount = 0

        for (start in 0 until totalPixels) {
            if (labels[start] != 0) continue
            if (keepMask != null && !keepMask[start]) continue
            if (classConfidences[start * classCount + faceClassIndex] < FACE_SKIN_THRESHOLD) continue

            currentLabel++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = currentLabel
            var count = 0

            while (head < tail) {
                val idx = queue[head++]
                count++
                val x = idx % maskWidth
                val y = idx / maskWidth

                if (x > 0) {
                    val n = idx - 1
                    if (labels[n] == 0 && (keepMask == null || keepMask[n]) &&
                        classConfidences[n * classCount + faceClassIndex] >= FACE_SKIN_THRESHOLD
                    ) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (x + 1 < maskWidth) {
                    val n = idx + 1
                    if (labels[n] == 0 && (keepMask == null || keepMask[n]) &&
                        classConfidences[n * classCount + faceClassIndex] >= FACE_SKIN_THRESHOLD
                    ) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - maskWidth
                    if (labels[n] == 0 && (keepMask == null || keepMask[n]) &&
                        classConfidences[n * classCount + faceClassIndex] >= FACE_SKIN_THRESHOLD
                    ) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
                if (y + 1 < maskHeight) {
                    val n = idx + maskWidth
                    if (labels[n] == 0 && (keepMask == null || keepMask[n]) &&
                        classConfidences[n * classCount + faceClassIndex] >= FACE_SKIN_THRESHOLD
                    ) {
                        labels[n] = currentLabel
                        queue[tail++] = n
                    }
                }
            }

            if (count > bestCount) {
                bestCount = count
                bestLabel = currentLabel
            }
        }

        val minPixels = minFacePixelCount(totalPixels)
        if (bestLabel == 0 || bestCount < minPixels) {
            return emptyHeadDetection()
        }

        var minX = maskWidth
        var minY = maskHeight
        var maxX = -1
        var maxY = -1
        var sumW = 0.0
        var sumWX = 0.0
        var sumWY = 0.0

        for (y in 0 until maskHeight) {
            val rowOffset = y * maskWidth
            for (x in 0 until maskWidth) {
                val idx = rowOffset + x
                if (labels[idx] != bestLabel) continue
                val w = classConfidences[idx * classCount + faceClassIndex].toDouble()
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                sumW += w
                sumWX += w * (x + 0.5)
                sumWY += w * (y + 0.5)
            }
        }

        val faceBox = PixelBox(left = minX, top = minY, right = maxX + 1, bottom = maxY + 1)
        val minHeightPx = max(3, (maskHeight * 0.02f).roundToInt())
        if (faceBox.isEmpty || faceBox.height < minHeightPx) {
            return emptyHeadDetection()
        }

        val faceCenterX = if (sumW > 0.0) (sumWX / sumW).toFloat() else faceBox.centerX
        val faceCenterY = if (sumW > 0.0) (sumWY / sumW).toFloat() else faceBox.centerY

        // Approximate pose asymmetry heuristic from left/right face-skin distribution around bbox center.
        val midX = faceBox.centerX
        var leftMass = 0.0
        var rightMass = 0.0
        var leftSumY = 0.0
        var rightSumY = 0.0
        for (y in faceBox.top until faceBox.bottom) {
            val rowOffset = y * maskWidth
            for (x in faceBox.left until faceBox.right) {
                val idx = rowOffset + x
                if (labels[idx] != bestLabel) continue
                val w = classConfidences[idx * classCount + faceClassIndex].toDouble()
                if (x + 0.5f < midX) {
                    leftMass += w
                    leftSumY += w * (y + 0.5)
                } else {
                    rightMass += w
                    rightSumY += w * (y + 0.5)
                }
            }
        }
        val totalMass = leftMass + rightMass
        val massAsymmetry = if (totalMass > 0.0) (abs(leftMass - rightMass) / totalMass).toFloat() else 0f
        val verticalAsymmetry = if (leftMass > 0.0 && rightMass > 0.0 && faceBox.height > 0) {
            val leftMeanY = leftSumY / leftMass
            val rightMeanY = rightSumY / rightMass
            (abs(leftMeanY - rightMeanY) / faceBox.height.toDouble()).toFloat()
        } else {
            0f
        }
        val faceAspect = faceBox.width.toFloat() / faceBox.height.toFloat()
        val profileScore = if (faceAspect < NARROW_PROFILE_ASPECT_THRESHOLD) 0.5f else 0f
        val asymmetryScore = maxOf(massAsymmetry, verticalAsymmetry * 1.5f, profileScore).coerceIn(0f, 1f)
        val isLikelyNotFrontal = asymmetryScore >= NOT_FRONTAL_ASYMMETRY_THRESHOLD

        // Extend head box upward (and slightly sideways above the chin) using HAIR pixels.
        val marginX = max(2, (faceBox.width * 0.35f).roundToInt())
        val hairSearchLeft = (faceBox.left - marginX).coerceAtLeast(0)
        val hairSearchRight = (faceBox.right + marginX).coerceAtMost(maskWidth)
        val maxRowGap = max(2, (faceBox.height * 0.15f).roundToInt())

        var headTop = faceBox.top
        var headLeft = faceBox.left
        var headRight = faceBox.right
        var hairIncluded = false
        var emptyRows = 0

        for (y in (faceBox.top - 1) downTo 0) {
            var rowHasHair = false
            val rowOffset = y * maskWidth
            for (x in hairSearchLeft until hairSearchRight) {
                val idx = rowOffset + x
                if (keepMask != null && !keepMask[idx]) continue
                if (classConfidences[idx * classCount + hairClassIndex] >= HAIR_THRESHOLD) {
                    rowHasHair = true
                    if (x < headLeft) headLeft = x
                    if (x + 1 > headRight) headRight = x + 1
                }
            }
            if (rowHasHair) {
                headTop = y
                hairIncluded = true
                emptyRows = 0
            } else {
                emptyRows++
                if (emptyRows > maxRowGap) break
            }
        }

        // Also capture side hair alongside the face strictly above the chin (`y < faceBox.bottom`).
        for (y in faceBox.top until faceBox.bottom) {
            val rowOffset = y * maskWidth
            for (x in hairSearchLeft until hairSearchRight) {
                val idx = rowOffset + x
                if (keepMask != null && !keepMask[idx]) continue
                if (classConfidences[idx * classCount + hairClassIndex] >= HAIR_THRESHOLD) {
                    hairIncluded = true
                    if (x < headLeft) headLeft = x
                    if (x + 1 > headRight) headRight = x + 1
                }
            }
        }

        val headBox = PixelBox(
            left = headLeft,
            top = headTop,
            right = headRight,
            bottom = faceBox.bottom
        )

        return HeadDetectionResult(
            hasFace = true,
            faceBox = faceBox,
            headBox = headBox,
            faceCenterX = faceCenterX,
            faceCenterY = faceCenterY,
            faceHeightFraction = faceBox.height.toFloat() / maskHeight.toFloat(),
            headHeightFraction = headBox.height.toFloat() / maskHeight.toFloat(),
            asymmetryScore = asymmetryScore,
            isLikelyNotFrontal = isLikelyNotFrontal,
            hairIncluded = hairIncluded,
            facePixelCount = bestCount
        )
    }

    /**
     * Computes a head-aware crop (and pad, if the source is too small or head is near an edge).
     * Never upscales beyond [MAX_UPSCALE_FACTOR] (2x).
     */
    fun computeCropPlan(
        sourceWidth: Int,
        sourceHeight: Int,
        maskWidth: Int,
        maskHeight: Int,
        targetWidthPx: Int,
        targetHeightPx: Int,
        headHeightRange: HeadHeightRange,
        headDetection: HeadDetectionResult
    ): HeadAwareCropPlan {
        require(sourceWidth > 0 && sourceHeight > 0) { "Source dimensions must be positive." }
        require(maskWidth > 0 && maskHeight > 0) { "Mask dimensions must be positive." }
        require(targetWidthPx > 0 && targetHeightPx > 0) { "Target dimensions must be positive." }

        val targetAspect = targetWidthPx.toDouble() / targetHeightPx.toDouble()
        val headBox = headDetection.headBox

        if (!headDetection.hasFace || headBox == null || headBox.isEmpty) {
            val center = CanvasTransformTool.calculateCenterCropRect(
                srcWidth = sourceWidth,
                srcHeight = sourceHeight,
                aspectWidth = targetWidthPx,
                aspectHeight = targetHeightPx
            )
            val wouldUpscale = targetHeightPx.toFloat() / center.height.toFloat()
            val upscaleClamped = wouldUpscale > MAX_UPSCALE_FACTOR
            val cropH = if (upscaleClamped) {
                (targetHeightPx.toFloat() / MAX_UPSCALE_FACTOR).roundToInt().coerceAtLeast(center.height)
            } else {
                center.height
            }
            val cropW = if (upscaleClamped) {
                (cropH * targetAspect).roundToInt().coerceAtLeast(center.width)
            } else {
                center.width
            }
            val cropLeft = (sourceWidth - cropW) / 2
            val cropTop = (sourceHeight - cropH) / 2
            return finalizeCropPlan(
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropW = cropW,
                cropH = cropH,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                targetWidthPx = targetWidthPx,
                targetHeightPx = targetHeightPx,
                wouldUpscaleFactor = wouldUpscale,
                upscaleClamped = upscaleClamped,
                srcHeadHeight = 0f,
                usedFallbackCenterCrop = true
            )
        }

        val scaleX = sourceWidth.toFloat() / maskWidth.toFloat()
        val scaleY = sourceHeight.toFloat() / maskHeight.toFloat()
        val srcHeadTop = headBox.top * scaleY
        val srcHeadBottom = headBox.bottom * scaleY
        val srcHeadHeight = (srcHeadBottom - srcHeadTop).coerceAtLeast(1f)
        val srcCenterX = (headDetection.faceCenterX ?: headBox.centerX) * scaleX

        val desiredCropH = srcHeadHeight / headHeightRange.targetFraction
        val wouldUpscale = targetHeightPx.toFloat() / desiredCropH
        val upscaleClamped = wouldUpscale > MAX_UPSCALE_FACTOR
        val cropH = if (upscaleClamped) {
            max(desiredCropH, targetHeightPx.toFloat() / MAX_UPSCALE_FACTOR)
        } else {
            desiredCropH
        }
        val cropW = (cropH * targetAspect).toFloat()

        val effectiveHeadFrac = (srcHeadHeight / cropH).coerceIn(0.01f, 1f)
        val remainingFrac = (1f - effectiveHeadFrac).coerceAtLeast(0f)
        val headroomFrac = (remainingFrac * HEADROOM_SHARE).coerceAtLeast(
            if (remainingFrac > MIN_HEADROOM_FRACTION) MIN_HEADROOM_FRACTION else remainingFrac * 0.5f
        )

        var cropTop = srcHeadTop - cropH * headroomFrac
        val cropBottom = cropTop + cropH
        if (cropBottom > sourceHeight) {
            // Pull bottom edge back toward sourceHeight to avoid an awkward floating-torso gap,
            // while capping headroom so the head stays framed cleanly.
            val excessBottom = cropBottom - sourceHeight
            val maxCropTopShift = (srcHeadTop - cropH * MAX_HEADROOM_FRACTION)
            val maxShiftUp = (cropTop - maxCropTopShift).coerceAtLeast(0f)
            cropTop -= min(excessBottom, maxShiftUp)
        }

        val cropLeft = srcCenterX - cropW / 2f

        return finalizeCropPlan(
            cropLeft = cropLeft.roundToInt(),
            cropTop = cropTop.roundToInt(),
            cropW = cropW.roundToInt().coerceAtLeast(1),
            cropH = cropH.roundToInt().coerceAtLeast(1),
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            targetWidthPx = targetWidthPx,
            targetHeightPx = targetHeightPx,
            wouldUpscaleFactor = wouldUpscale,
            upscaleClamped = upscaleClamped,
            srcHeadHeight = srcHeadHeight,
            usedFallbackCenterCrop = false
        )
    }

    /**
     * Computes simple, approximate brightness (mean perceived luminance 0..255) and sharpness
     * (variance of 3x3 Laplacian) metrics over [region] (or the full pixel buffer if null).
     */
    fun computeImageQualityMetrics(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        region: PixelBox? = null
    ): ImageQualityMetrics {
        require(width > 0 && height > 0 && argbPixels.size >= width * height) {
            "Invalid pixel buffer for ${width}x$height"
        }
        val left = (region?.left ?: 0).coerceIn(0, width - 1)
        val top = (region?.top ?: 0).coerceIn(0, height - 1)
        val right = (region?.right ?: width).coerceIn(left + 1, width)
        val bottom = (region?.bottom ?: height).coerceIn(top + 1, height)
        val rw = right - left
        val rh = bottom - top

        val luma = DoubleArray(rw * rh)
        var sumLuma = 0.0
        for (y in 0 until rh) {
            val srcRow = (top + y) * width + left
            val dstRow = y * rw
            for (x in 0 until rw) {
                val argb = argbPixels[srcRow + x]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val lum = 0.299 * r + 0.587 * g + 0.114 * b
                luma[dstRow + x] = lum
                sumLuma += lum
            }
        }
        val meanLuma = sumLuma / luma.size

        var lapCount = 0
        var sumLap = 0.0
        var sumLapSq = 0.0
        if (rw >= 3 && rh >= 3) {
            for (y in 1 until rh - 1) {
                val row = y * rw
                for (x in 1 until rw - 1) {
                    val idx = row + x
                    val lap = 4.0 * luma[idx] -
                        luma[idx - 1] - luma[idx + 1] -
                        luma[idx - rw] - luma[idx + rw]
                    sumLap += lap
                    sumLapSq += lap * lap
                    lapCount++
                }
            }
        }
        val lapVar = if (lapCount > 0) {
            val meanLap = sumLap / lapCount
            (sumLapSq / lapCount - meanLap * meanLap).coerceAtLeast(0.0)
        } else {
            Double.NaN
        }

        val isTooDark = meanLuma < DARK_MEAN_LUMA_THRESHOLD
        val isTooBlurry = !lapVar.isNaN() && lapVar < BLUR_LAPLACIAN_VAR_THRESHOLD
        return ImageQualityMetrics(
            meanLuminance = meanLuma,
            laplacianVariance = if (lapVar.isNaN()) 0.0 else lapVar,
            isTooDark = isTooDark,
            isTooBlurry = isTooBlurry
        )
    }

    /**
     * Collects user-facing warnings from segmentation, head detection, crop geometry, preset
     * verification status, and optional brightness/blur heuristics.
     */
    fun buildWarnings(
        components: ForegroundComponentsResult,
        headDetection: HeadDetectionResult,
        cropPlan: HeadAwareCropPlan,
        headHeightRange: HeadHeightRange,
        qualityMetrics: ImageQualityMetrics? = null
    ): List<PassportWarning> = buildList {
        if (!headHeightRange.isVerified) {
            add(
                PassportWarning(
                    code = PassportWarningCode.UNVERIFIED_HEAD_RANGE,
                    message = "UNVERIFIED head height range for this preset; using default " +
                        "${(headHeightRange.minFraction * 100).roundToInt()}–${(headHeightRange.maxFraction * 100).roundToInt()}%."
                )
            )
        }
        if (!headDetection.hasFace) {
            add(
                PassportWarning(
                    code = PassportWarningCode.NO_FACE_FOUND,
                    message = "No face found; fell back to centered crop."
                )
            )
        } else {
            if (headDetection.faceHeightFraction < MIN_FACE_HEIGHT_WARNING_FRACTION) {
                add(
                    PassportWarning(
                        code = PassportWarningCode.FACE_TOO_SMALL,
                        message = "Face is too small (${(headDetection.faceHeightFraction * 100f).roundToInt()}% of photo height; minimum is 15%)."
                    )
                )
            }
            if (headDetection.isLikelyNotFrontal) {
                add(
                    PassportWarning(
                        code = PassportWarningCode.NOT_FRONTAL,
                        message = "Face may not be frontal (approximate, asymmetry=${(headDetection.asymmetryScore * 100f).roundToInt()}%).",
                        isApproximate = true
                    )
                )
            }
        }
        if (components.hasMultiplePeople) {
            add(
                PassportWarning(
                    code = PassportWarningCode.MULTIPLE_PEOPLE,
                    message = "Multiple people detected in photo; kept only the largest person."
                )
            )
        }
        if (cropPlan.upscaleClamped) {
            add(
                PassportWarning(
                    code = PassportWarningCode.UPSCALE_EXCEEDS_LIMIT,
                    message = "Source resolution is too low; crop would upscale " +
                        "${String.format(Locale.US, "%.1f", cropPlan.wouldUpscaleFactor)}x " +
                        "(clamped to ${String.format(Locale.US, "%.1f", MAX_UPSCALE_FACTOR)}x max)."
                )
            )
        }
        if (qualityMetrics != null) {
            if (qualityMetrics.isTooBlurry) {
                add(
                    PassportWarning(
                        code = PassportWarningCode.IMAGE_TOO_BLURRY,
                        message = "Photo may be too blurry (approximate, sharpness=${String.format(Locale.US, "%.0f", qualityMetrics.laplacianVariance)}).",
                        isApproximate = true
                    )
                )
            }
            if (qualityMetrics.isTooDark) {
                add(
                    PassportWarning(
                        code = PassportWarningCode.IMAGE_TOO_DARK,
                        message = "Photo may be too dark (approximate, brightness=${String.format(Locale.US, "%.0f", qualityMetrics.meanLuminance)}/255).",
                        isApproximate = true
                    )
                )
            }
        }
    }

    /**
     * Full pure-Kotlin analysis pipeline: connected components -> head detection -> crop plan -> warnings.
     */
    fun analyzeAndPlan(
        sourceWidth: Int,
        sourceHeight: Int,
        maskWidth: Int,
        maskHeight: Int,
        classConfidences: FloatArray,
        targetWidthPx: Int,
        targetHeightPx: Int,
        headHeightRange: HeadHeightRange,
        classCount: Int = AlphaMaskBuilder.MODEL_NUM_CLASSES,
        qualityMetrics: ImageQualityMetrics? = null
    ): HeadAwareAnalysis {
        val components = filterLargestForegroundComponent(
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            classConfidences = classConfidences,
            classCount = classCount
        )
        val headDetection = detectHead(
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            classConfidences = classConfidences,
            keepMask = components.keepMask,
            classCount = classCount
        )
        val cropPlan = computeCropPlan(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            targetWidthPx = targetWidthPx,
            targetHeightPx = targetHeightPx,
            headHeightRange = headHeightRange,
            headDetection = headDetection
        )
        val warnings = buildWarnings(
            components = components,
            headDetection = headDetection,
            cropPlan = cropPlan,
            headHeightRange = headHeightRange,
            qualityMetrics = qualityMetrics
        )
        return HeadAwareAnalysis(
            components = components,
            headDetection = headDetection,
            cropPlan = cropPlan,
            warnings = warnings
        )
    }

    private fun finalizeCropPlan(
        cropLeft: Int,
        cropTop: Int,
        cropW: Int,
        cropH: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidthPx: Int,
        targetHeightPx: Int,
        wouldUpscaleFactor: Float,
        upscaleClamped: Boolean,
        srcHeadHeight: Float,
        usedFallbackCenterCrop: Boolean
    ): HeadAwareCropPlan {
        val sampleLeft = cropLeft.coerceIn(0, sourceWidth)
        val sampleTop = cropTop.coerceIn(0, sourceHeight)
        val sampleRight = (cropLeft + cropW).coerceIn(0, sourceWidth)
        val sampleBottom = (cropTop + cropH).coerceIn(0, sourceHeight)
        val sampleRect = CropRect(
            left = sampleLeft,
            top = sampleTop,
            width = (sampleRight - sampleLeft).coerceAtLeast(0),
            height = (sampleBottom - sampleTop).coerceAtLeast(0)
        )

        val sx = targetWidthPx.toDouble() / cropW.toDouble()
        val sy = targetHeightPx.toDouble() / cropH.toDouble()
        val dstLeft = ((sampleLeft - cropLeft) * sx).roundToInt().coerceIn(0, targetWidthPx)
        val dstTop = ((sampleTop - cropTop) * sy).roundToInt().coerceIn(0, targetHeightPx)
        val dstRight = ((sampleRight - cropLeft) * sx).roundToInt().coerceIn(dstLeft, targetWidthPx)
        val dstBottom = ((sampleBottom - cropTop) * sy).roundToInt().coerceIn(dstTop, targetHeightPx)
        val destRect = CropRect(
            left = dstLeft,
            top = dstTop,
            width = (dstRight - dstLeft).coerceAtLeast(0),
            height = (dstBottom - dstTop).coerceAtLeast(0)
        )

        val wasPadded = sampleLeft > cropLeft ||
            sampleTop > cropTop ||
            sampleRight < cropLeft + cropW ||
            sampleBottom < cropTop + cropH

        val scaleFactor = targetHeightPx.toFloat() / cropH.toFloat()
        val measuredHeadFraction = if (srcHeadHeight > 0f) {
            (srcHeadHeight / cropH.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        return HeadAwareCropPlan(
            srcRect = CropRect(cropLeft, cropTop, cropW, cropH),
            sampleRect = sampleRect,
            destRect = destRect,
            outputWidth = targetWidthPx,
            outputHeight = targetHeightPx,
            scaleFactor = scaleFactor,
            wouldUpscaleFactor = wouldUpscaleFactor,
            upscaleClamped = upscaleClamped,
            measuredHeadFraction = measuredHeadFraction,
            wasPadded = wasPadded,
            usedFallbackCenterCrop = usedFallbackCenterCrop
        )
    }

    private fun minFacePixelCount(totalPixels: Int): Int = max(4, (totalPixels * 0.00025f).toInt())

    private fun emptyHeadDetection() = HeadDetectionResult(
        hasFace = false,
        faceBox = null,
        headBox = null,
        faceCenterX = null,
        faceCenterY = null,
        faceHeightFraction = 0f,
        headHeightFraction = 0f,
        asymmetryScore = 0f,
        isLikelyNotFrontal = false,
        hairIncluded = false,
        facePixelCount = 0
    )
}
