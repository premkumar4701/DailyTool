package io.github.premkumar4701.dailytool.domain.skills.registry.parser

import kotlin.math.ceil
import kotlin.math.roundToInt

sealed interface FileSizeParseResult {
    data class Max(val maxKb: Int, val fromKb: Int? = null) : FileSizeParseResult
    data class Range(val minKb: Int, val maxKb: Int) : FileSizeParseResult
    data class Ambiguous(val rawInput: String, val reason: String) : FileSizeParseResult
    data class Invalid(val rawInput: String, val reason: String) : FileSizeParseResult
}

object FileSizeParser {

    // Uses 1024 KB = 1 MB to stay consistent with CanvasTransformTool binary-search compression (bytes / 1024.0).
    private const val KB_PER_MB = 1024.0

    private val RANGE_REGEX = Regex(
        """(?i)\bbetween\s+(\d+(?:\.\d+)?)\s*(mb|m|kb|k|bytes?|b)?\s+and\s+(\d+(?:\.\d+)?)\s*(mb|m|kb|k|bytes?|b)\b"""
    )
    private val FROM_TO_REGEX = Regex(
        """(?i)\bfrom\s+(\d+(?:\.\d+)?)\s*(mb|m|kb|k|bytes?|b)?\s+to\s+(\d+(?:\.\d+)?)\s*(mb|m|kb|k|bytes?|b)\b"""
    )
    private val SINGLE_WITH_UNIT_REGEX = Regex(
        """(?i)(?:(?:under|max|maximum|less\s+than|below|at\s+most|upto|up\s+to|<=|<)\s*)?(\d+(?:\.\d+)?)\s*(mb|m|kb|k|bytes?|b)\b"""
    )
    private val BARE_NUMBER_REGEX = Regex("""\b\d+(?:\.\d+)?\b""")

    fun parse(raw: String): FileSizeParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return FileSizeParseResult.Invalid(raw, "Empty file-size input")
        }

        RANGE_REGEX.find(trimmed)?.let { match ->
            val firstVal = match.groupValues[1].toDoubleOrNull()
            val secondVal = match.groupValues[3].toDoubleOrNull()
            val secondUnit = match.groupValues[4]
            val firstUnit = match.groupValues[2].ifBlank { secondUnit }

            if (firstVal == null || secondVal == null || firstVal <= 0.0 || secondVal <= 0.0) {
                return FileSizeParseResult.Invalid(raw, "File-size bounds must be positive")
            }

            val firstKb = toKb(firstVal, firstUnit)
            val secondKb = toKb(secondVal, secondUnit)
            return if (firstKb <= secondKb) {
                FileSizeParseResult.Range(minKb = firstKb, maxKb = secondKb)
            } else {
                FileSizeParseResult.Range(minKb = secondKb, maxKb = firstKb)
            }
        }

        FROM_TO_REGEX.find(trimmed)?.let { match ->
            val fromVal = match.groupValues[1].toDoubleOrNull()
            val toVal = match.groupValues[3].toDoubleOrNull()
            val toUnit = match.groupValues[4]
            val fromUnit = match.groupValues[2].ifBlank { toUnit }

            if (fromVal == null || toVal == null || fromVal <= 0.0 || toVal <= 0.0) {
                return FileSizeParseResult.Invalid(raw, "File-size values must be positive")
            }

            return FileSizeParseResult.Max(
                maxKb = toKb(toVal, toUnit),
                fromKb = toKb(fromVal, fromUnit)
            )
        }

        SINGLE_WITH_UNIT_REGEX.find(trimmed)?.let { match ->
            val value = match.groupValues[1].toDoubleOrNull()
            val unit = match.groupValues[2]
            if (value == null || value <= 0.0) {
                return FileSizeParseResult.Invalid(raw, "File size must be positive")
            }
            return FileSizeParseResult.Max(maxKb = toKb(value, unit))
        }

        if (BARE_NUMBER_REGEX.containsMatchIn(trimmed)) {
            return FileSizeParseResult.Ambiguous(
                rawInput = raw,
                reason = "Missing file-size unit (specify KB or MB)"
            )
        }

        return FileSizeParseResult.Invalid(raw, "Unrecognized file-size format")
    }

    private fun toKb(value: Double, unit: String): Int = when (unit.trim().lowercase()) {
        "mb", "m" -> (value * KB_PER_MB).roundToInt()
        "kb", "k" -> value.roundToInt().coerceAtLeast(1)
        "b", "byte", "bytes" -> ceil(value / 1024.0).toInt().coerceAtLeast(1)
        else -> value.roundToInt().coerceAtLeast(1)
    }
}
