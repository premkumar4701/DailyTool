package io.github.premkumar4701.dailytool.domain.skills.registry.parser

import io.github.premkumar4701.dailytool.domain.skills.registry.model.AspectRatio
import io.github.premkumar4701.dailytool.domain.skills.registry.model.LengthUnit
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PixelSize
import kotlin.math.roundToInt

sealed interface DimensionParseResult {
    data class Size(val value: PixelSize) : DimensionParseResult
    data class Ratio(val value: AspectRatio) : DimensionParseResult
    data class Ambiguous(val rawInput: String, val reason: String) : DimensionParseResult
    data class Invalid(val rawInput: String, val reason: String) : DimensionParseResult
}

object DimensionParser {

    const val DEFAULT_DPI = 300.0
    private const val MM_PER_INCH = 25.4
    private const val CM_PER_INCH = 2.54

    private val RATIO_REGEX = Regex("""^\s*(\d+)\s*:\s*(\d+)\s*$""")
    private val PAIR_REGEX = Regex(
        """(?i)(?:^|\s)(\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?\s*[x×]\s*(\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?(?:\s|$)"""
    )
    private val SINGLE_NUMBER_WITH_OPTIONAL_UNIT = Regex(
        """(?i)\b(\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?\b"""
    )

    fun parse(raw: String, dpi: Double = DEFAULT_DPI): DimensionParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return DimensionParseResult.Invalid(raw, "Empty dimension input")
        }
        if (dpi <= 0.0) {
            return DimensionParseResult.Invalid(raw, "DPI must be positive")
        }

        RATIO_REGEX.matchEntire(trimmed)?.let { match ->
            val w = match.groupValues[1].toIntOrNull()
            val h = match.groupValues[2].toIntOrNull()
            return if (w != null && h != null && w > 0 && h > 0) {
                DimensionParseResult.Ratio(AspectRatio(w, h))
            } else {
                DimensionParseResult.Invalid(raw, "Aspect ratio values must be positive integers")
            }
        }

        PAIR_REGEX.find(trimmed)?.let { match ->
            val rawW = match.groupValues[1].toDoubleOrNull()
            val unitWToken = match.groupValues[2]
            val rawH = match.groupValues[3].toDoubleOrNull()
            val unitHToken = match.groupValues[4]

            if (rawW == null || rawH == null || rawW <= 0.0 || rawH <= 0.0) {
                return DimensionParseResult.Invalid(raw, "Dimensions must be positive numbers")
            }

            // Bare WxH pairs default to px; if only one side carries a unit, inherit it for the other.
            val sharedUnitToken = unitWToken.ifBlank { unitHToken }
            val unitW = if (unitWToken.isNotBlank()) parseUnit(unitWToken) else parseUnit(sharedUnitToken)
            val unitH = if (unitHToken.isNotBlank()) parseUnit(unitHToken) else parseUnit(sharedUnitToken)

            val widthPx = toPixels(rawW, unitW, dpi)
            val heightPx = toPixels(rawH, unitH, dpi)
            if (widthPx <= 0 || heightPx <= 0) {
                return DimensionParseResult.Invalid(raw, "Converted pixel size must be at least 1x1")
            }

            return DimensionParseResult.Size(
                PixelSize(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    widthUnit = unitW,
                    heightUnit = unitH,
                    dpi = dpi
                )
            )
        }

        SINGLE_NUMBER_WITH_OPTIONAL_UNIT.find(trimmed)?.let { match ->
            if (match.groupValues[2].isBlank()) {
                return DimensionParseResult.Ambiguous(
                    rawInput = raw,
                    reason = "Single value without unit or second dimension (specify e.g. '50x50 px', '50mm', or 'under 50 KB')"
                )
            }
            return DimensionParseResult.Ambiguous(
                rawInput = raw,
                reason = "Only one dimension supplied (specify both width and height, e.g. '120x120 px')"
            )
        }

        return DimensionParseResult.Invalid(raw, "Unrecognized dimension format")
    }

    fun toPixels(value: Double, unit: LengthUnit, dpi: Double = DEFAULT_DPI): Int = when (unit) {
        LengthUnit.PX -> value.roundToInt()
        LengthUnit.IN -> (value * dpi).roundToInt()
        LengthUnit.MM -> ((value / MM_PER_INCH) * dpi).roundToInt()
        LengthUnit.CM -> ((value / CM_PER_INCH) * dpi).roundToInt()
    }

    private fun parseUnit(token: String): LengthUnit = when (token.trim().lowercase()) {
        "", "px", "pixel", "pixels" -> LengthUnit.PX
        "mm" -> LengthUnit.MM
        "cm" -> LengthUnit.CM
        "in", "inch", "inches", "\"" -> LengthUnit.IN
        else -> LengthUnit.PX
    }
}
