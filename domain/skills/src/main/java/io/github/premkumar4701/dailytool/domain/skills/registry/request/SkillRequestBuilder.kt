package io.github.premkumar4701.dailytool.domain.skills.registry.request

import io.github.premkumar4701.dailytool.domain.skills.registry.ColorLookupResult
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.AspectRatio
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.LengthUnit
import io.github.premkumar4701.dailytool.domain.skills.registry.model.RequestValidationError
import io.github.premkumar4701.dailytool.domain.skills.registry.model.ResolvedBox
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.DimensionParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.DimensionParser
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable

object SkillRequestBuilder {

    private const val MAX_KB_LIMIT = 10_240
    private val SINGLE_DIM_REGEX = Regex("""(?i)^\s*(-?\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?\s*$""")

    fun build(
        dispatch: RoutingResult.Dispatch,
        dpi: Double = DimensionParser.DEFAULT_DPI
    ): RequestBuildResult {
        val errors = mutableListOf<RequestValidationError>()
        val slots = dispatch.slots

        return when (dispatch.skillId) {
            SkillRegistry.ID_RESIZE_COMPRESS_PHOTO -> buildResizeCompress(slots, dpi, errors)
            SkillRegistry.ID_PASSPORT_PHOTO -> buildPassport(slots, dpi, errors)
            SkillRegistry.ID_RECOLOR_GARMENT -> buildRecolor(slots, errors)
            SkillRegistry.ID_REMOVE_BACKGROUND -> buildRemoveBackground(slots, errors)
            SkillRegistry.ID_INPAINT_BLEMISH -> buildInpaint(slots, errors)
            SkillRegistry.ID_SUMMARIZE_DOCUMENT -> buildSummarize(slots, errors)
            SkillRegistry.ID_SEARCH_DOCUMENT -> buildSearch(slots, errors)
            SkillRegistry.ID_SMART_PATCH -> buildSmartPatch(slots, errors)
            else -> RequestBuildResult.Invalid(
                skillId = dispatch.skillId,
                errors = listOf(RequestValidationError("skillId", "Unsupported or non-executable skill '${dispatch.skillId}'"))
            )
        }
    }

    private fun buildResizeCompress(
        slots: Map<String, Any?>,
        dpi: Double,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val widthPx = parseOptionalDimension(slots["width"], "width", dpi, errors)
        val heightPx = parseOptionalDimension(slots["height"], "height", dpi, errors)
        val ratio = parseOptionalAspectRatio(slots["aspect_ratio"], errors)
        val maxKb = parseOptionalKb(slots["max_kb"], "max_kb", errors)
        val minKb = parseOptionalKb(slots["min_kb"], "min_kb", errors)

        if (minKb != null && maxKb == null) {
            errors += RequestValidationError("min_kb", "min_kb requires max_kb to be set")
        }
        if (minKb != null && maxKb != null && minKb > maxKb) {
            errors += RequestValidationError("min_kb", "min_kb ($minKb) cannot be greater than max_kb ($maxKb)")
        }

        val fitMode = parseFitMode(slots["fit_mode"], errors)
        val padColorHex = parseOptionalColor(slots["pad_color"], "pad_color", errors) ?: "#FFFFFF"
        val bgColorHex = parseOptionalColor(slots["background_color"], "background_color", errors)

        if (widthPx == null && heightPx == null && ratio == null && maxKb == null && errors.isEmpty()) {
            errors += RequestValidationError("slots", "At least one of width, height, aspect_ratio, or max_kb is required")
        }

        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, errors)
        } else {
            RequestBuildResult.Valid(
                SkillExecutionRequest.ResizeCompressPhoto(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    aspectRatio = ratio,
                    maxKb = maxKb,
                    minKb = minKb,
                    fitMode = fitMode,
                    padColorHex = padColorHex,
                    backgroundColorHex = bgColorHex
                )
            )
        }
    }

    private fun buildPassport(
        slots: Map<String, Any?>,
        dpi: Double,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val rawPreset = slots["preset_id"] as? String
        val preset = rawPreset?.let { PassportPresetTable.findByIdOrAlias(it) }
        if (preset == null) {
            errors += RequestValidationError("preset_id", "Unknown or missing passport preset '$rawPreset'")
            return RequestBuildResult.Invalid(SkillRegistry.ID_PASSPORT_PHOTO, errors)
        }

        val widthOverride = parseOptionalDimension(slots["width"], "width", dpi, errors)
        val heightOverride = parseOptionalDimension(slots["height"], "height", dpi, errors)
        val bgColorHex = parseOptionalColor(slots["background_color"], "background_color", errors)
            ?: preset.defaultBackgroundHex
        val maxKb = if (slots["max_kb"] != null) {
            parseOptionalKb(slots["max_kb"], "max_kb", errors)
        } else {
            preset.maxFileSizeKb
        }

        val finalW = widthOverride ?: preset.targetWidthPx
        val finalH = heightOverride ?: preset.targetHeightPx
        val ratio = if (widthOverride != null && heightOverride != null) {
            AspectRatio(finalW, finalH)
        } else {
            AspectRatio(preset.aspectWidth, preset.aspectHeight)
        }

        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_PASSPORT_PHOTO, errors)
        } else {
            RequestBuildResult.Valid(
                SkillExecutionRequest.PassportPhoto(
                    preset = preset,
                    widthPx = finalW,
                    heightPx = finalH,
                    aspectRatio = ratio,
                    backgroundColorHex = bgColorHex,
                    maxKb = maxKb
                )
            )
        }
    }

    private fun buildRecolor(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val colorHex = parseRequiredColor(slots["target_color"], "target_color", errors)
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_RECOLOR_GARMENT, errors)
        } else {
            RequestBuildResult.Valid(SkillExecutionRequest.RecolorGarment(targetColorHex = colorHex!!))
        }
    }

    private fun buildRemoveBackground(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val colorHex = parseRequiredColor(slots["replacement_color"], "replacement_color", errors)
        val imageId = (slots["replacement_image_id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_REMOVE_BACKGROUND, errors)
        } else {
            RequestBuildResult.Valid(
                SkillExecutionRequest.RemoveBackground(
                    replacementColorHex = colorHex!!,
                    replacementImageId = imageId
                )
            )
        }
    }

    private fun buildInpaint(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val rawBox = slots["bounding_box"] as? List<*>
        val coords = rawBox?.mapNotNull { (it as? Number)?.toInt() }
        if (coords == null || coords.size != 4) {
            errors += RequestValidationError("bounding_box", "bounding_box must be 4 integer coordinates [x1, y1, x2, y2]")
            return RequestBuildResult.Invalid(SkillRegistry.ID_INPAINT_BLEMISH, errors)
        }
        val (x1, y1, x2, y2) = coords
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) {
            errors += RequestValidationError("bounding_box", "bounding_box coordinates must be non-negative")
        }
        if (x2 <= x1 || y2 <= y1) {
            errors += RequestValidationError("bounding_box", "bounding_box requires x2 > x1 and y2 > y1, got $coords")
        }
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_INPAINT_BLEMISH, errors)
        } else {
            RequestBuildResult.Valid(SkillExecutionRequest.InpaintBlemish(ResolvedBox(x1, y1, x2, y2)))
        }
    }

    private fun buildSummarize(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val rawDepth = (slots["depth"] as? String)?.trim()?.lowercase() ?: "brief"
        val depth = SummaryDepth.entries.find { it.wireName == rawDepth }
        if (depth == null) {
            errors += RequestValidationError("depth", "Invalid summary depth '$rawDepth' (expected brief or detailed)")
        }
        val focusSection = (slots["focus_section"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_SUMMARIZE_DOCUMENT, errors)
        } else {
            RequestBuildResult.Valid(
                SkillExecutionRequest.SummarizeDocument(depth = depth!!, focusSection = focusSection)
            )
        }
    }

    private fun buildSearch(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val query = (slots["query"] as? String)?.trim()
        if (query.isNullOrEmpty()) {
            errors += RequestValidationError("query", "query cannot be blank")
        }
        val rawMode = (slots["search_type"] as? String)?.trim()?.lowercase() ?: "exact"
        val mode = SearchMode.entries.find { it.wireName == rawMode }
        if (mode == null) {
            errors += RequestValidationError("search_type", "Invalid search_type '$rawMode' (expected exact or regex)")
        } else if (mode == SearchMode.REGEX && !query.isNullOrEmpty()) {
            val regexCheck = runCatching { Regex(query) }
            if (regexCheck.isFailure) {
                errors += RequestValidationError("query", "Invalid regex pattern '$query': ${regexCheck.exceptionOrNull()?.message}")
            }
        }
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_SEARCH_DOCUMENT, errors)
        } else {
            RequestBuildResult.Valid(SkillExecutionRequest.SearchDocument(query = query!!, mode = mode!!))
        }
    }

    private fun buildSmartPatch(
        slots: Map<String, Any?>,
        errors: MutableList<RequestValidationError>
    ): RequestBuildResult {
        val paragraph = (slots["target_paragraph"] as? Number)?.toInt()
        if (paragraph == null || paragraph < 1) {
            errors += RequestValidationError("target_paragraph", "target_paragraph must be >= 1, got '$paragraph'")
        }
        val replacement = (slots["replacement_text"] as? String)?.trim()
        if (replacement.isNullOrEmpty()) {
            errors += RequestValidationError("replacement_text", "replacement_text cannot be blank")
        }
        val rawPage = slots["page"]
        val page = if (rawPage != null) {
            val p = (rawPage as? Number)?.toInt()
            if (p == null || p < 1) {
                errors += RequestValidationError("page", "page must be >= 1, got '$rawPage'")
                null
            } else {
                p
            }
        } else {
            null
        }
        return if (errors.isNotEmpty()) {
            RequestBuildResult.Invalid(SkillRegistry.ID_SMART_PATCH, errors)
        } else {
            RequestBuildResult.Valid(
                SkillExecutionRequest.SmartPatch(
                    targetParagraph = paragraph!!,
                    replacementText = replacement!!,
                    page = page
                )
            )
        }
    }

    private fun parseOptionalDimension(
        raw: Any?,
        field: String,
        dpi: Double,
        errors: MutableList<RequestValidationError>
    ): Int? {
        if (raw == null) return null
        if (raw is Number) {
            val value = raw.toInt()
            if (value <= 0) {
                errors += RequestValidationError(field, "$field must be positive, got $value")
                return null
            }
            return value
        }
        val text = raw as? String ?: run {
            errors += RequestValidationError(field, "Invalid $field value '$raw'")
            return null
        }
        val match = SINGLE_DIM_REGEX.matchEntire(text)
        if (match == null) {
            errors += RequestValidationError(field, "Unrecognized dimension '$text' for $field")
            return null
        }
        val num = match.groupValues[1].toDoubleOrNull()
        if (num == null || num <= 0.0) {
            errors += RequestValidationError(field, "$field must be positive, got '$text'")
            return null
        }
        val unit = when (match.groupValues[2].trim().lowercase()) {
            "", "px", "pixel", "pixels" -> LengthUnit.PX
            "mm" -> LengthUnit.MM
            "cm" -> LengthUnit.CM
            "in", "inch", "inches", "\"" -> LengthUnit.IN
            else -> LengthUnit.PX
        }
        val px = DimensionParser.toPixels(num, unit, dpi)
        if (px <= 0) {
            errors += RequestValidationError(field, "$field converts to non-positive pixels ($px)")
            return null
        }
        return px
    }

    private fun parseOptionalAspectRatio(
        raw: Any?,
        errors: MutableList<RequestValidationError>
    ): AspectRatio? {
        if (raw == null) return null
        val text = raw as? String ?: run {
            errors += RequestValidationError("aspect_ratio", "Invalid aspect_ratio '$raw'")
            return null
        }
        return when (val parsed = DimensionParser.parse(text)) {
            is DimensionParseResult.Ratio -> parsed.value
            else -> {
                errors += RequestValidationError("aspect_ratio", "Invalid aspect_ratio '$text'")
                null
            }
        }
    }

    private fun parseOptionalKb(
        raw: Any?,
        field: String,
        errors: MutableList<RequestValidationError>
    ): Int? {
        if (raw == null) return null
        val value = (raw as? Number)?.toInt() ?: (raw as? String)?.toIntOrNull()
        if (value == null) {
            errors += RequestValidationError(field, "Invalid integer value '$raw' for $field")
            return null
        }
        if (value <= 0 || value > MAX_KB_LIMIT) {
            errors += RequestValidationError(field, "$field must be in 1..$MAX_KB_LIMIT KB, got $value")
            return null
        }
        return value
    }

    private fun parseFitMode(
        raw: Any?,
        errors: MutableList<RequestValidationError>
    ): FitMode {
        val text = (raw as? String)?.trim()?.lowercase() ?: return FitMode.CROP_TO_FILL
        return FitMode.entries.find { it.wireName == text } ?: run {
            errors += RequestValidationError("fit_mode", "Invalid fit_mode '$text'")
            FitMode.CROP_TO_FILL
        }
    }

    private fun parseOptionalColor(
        raw: Any?,
        field: String,
        errors: MutableList<RequestValidationError>
    ): String? {
        if (raw == null) return null
        val text = raw as? String ?: run {
            errors += RequestValidationError(field, "Invalid color '$raw'")
            return null
        }
        return when (val resolved = ColorTable.resolve(text)) {
            is ColorLookupResult.Found -> resolved.hex
            is ColorLookupResult.Unknown -> {
                errors += RequestValidationError(field, "Unknown color '$text' for $field")
                null
            }
        }
    }

    private fun parseRequiredColor(
        raw: Any?,
        field: String,
        errors: MutableList<RequestValidationError>
    ): String? {
        if (raw == null) {
            errors += RequestValidationError(field, "$field is required")
            return null
        }
        return parseOptionalColor(raw, field, errors)
    }
}
