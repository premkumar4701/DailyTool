package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.ColorLookupResult
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.DimensionParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.DimensionParser
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParser
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable

object SlotExtractor {

    private val HEX_COLOR_REGEX = Regex("""(?<!\w)#[0-9A-Fa-f]{3}(?:[0-9A-Fa-f]{3})?(?!\w)""")
    private val COLOR_NAMES_BY_LENGTH: List<String> = ColorTable.NAME_TO_HEX.keys.sortedByDescending { it.length }
    private val PRESET_ALIASES_BY_LENGTH: List<Pair<String, String>> = PassportPresetTable.ALL
        .flatMap { preset ->
            (listOf(preset.id) + preset.aliases).map { it.trim().lowercase() to preset.id }
        }
        .distinctBy { it.first }
        .sortedByDescending { it.first.length }

    private val PAIR_DIM_REGEX = Regex(
        """(?i)(?<!\w)(\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?\s*[x×]\s*(\d+(?:\.\d+)?)\s*(px|pixels?|mm|cm|in|inch|inches|")?(?![\w=])"""
    )
    private val RATIO_REGEX = Regex("""(?<!\d)(\d+)\s*:\s*(\d+)(?!\d)""")

    private val XY_COORDS_REGEX = Regex(
        """(?i)\bx1\s*=\s*(\d+)\s*,?\s*y1\s*=\s*(\d+)\s*,?\s*x2\s*=\s*(\d+)\s*,?\s*y2\s*=\s*(\d+)\b"""
    )
    private val FOUR_NUM_BOX_REGEX = Regex(
        """(?i)(?:\[\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\]|(?:box|coords?|coordinates|rectangle|at)\s+(\d+)[\s,]+(\d+)[\s,]+(\d+)[\s,]+(\d+)\b|(?<!\w)(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)(?!\w))"""
    )

    private val PARAGRAPH_NUM_REGEX = Regex("""(?i)\b(?:paragraph|para)\s*#?\s*(\d+)\b""")
    private val NUMERIC_ORDINAL_PARA_REGEX = Regex("""(?i)\b(\d+)(?:st|nd|rd|th)\s+(?:paragraph|para)\b""")
    private val ORDINAL_WORDS = mapOf(
        "opening" to 1, "initial" to 1, "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5,
        "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10
    )
    private val ORDINAL_PARA_REGEX = Regex(
        """(?i)\b(opening|initial|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)\s+(?:paragraph|para)\b"""
    )
    private val LAST_PARA_REGEX = Regex("""(?i)\b(last|final|closing)\s+(?:paragraph|para)\b""")
    private val PAGE_NUM_REGEX = Regex("""(?i)\b(?:page|pg|sheet|slide)\s*#?\s*(\d+)\b""")
    private val PAGE_RANGE_REGEX = Regex("""(?i)\bpages?\s*(\d+)\s*(?:to|-|–|through)\s*(\d+)\b""")

    private val BACKGROUND_CUE_REGEX = Regex("""(?i)\b(?:background|backdrop|bg)\b""")
    private val COLOR_BEFORE_BG_REGEX = Regex("""(?i)(.+?)\s+\b(?:background|backdrop|bg)\b""")
    private val COLOR_AFTER_BG_REGEX = Regex("""(?i)\b(?:background|backdrop|bg)\b(?:\s+(?:to|with|as|color|colour|is|:))?\s+(.+)$""")
    private val PAD_CUE_REGEX = Regex("""(?i)\bpad(?:ding|ded)?\b""")
    private val QUOTED_REPLACEMENT_REGEX = Regex(""""([^"]+)"""")
    private val UNCLOSED_QUOTE_REPLACEMENT_REGEX = Regex("""(?i)\b(?:with|to)\s+"([^"]+)$""")
    private val COLON_REPLACEMENT_REGEX = Regex(
        """(?i)\b(?:with|to\s+read|changing\s+(?:the\s+)?text\s+to|to)\s*:\s*(.+)$"""
    )

    private val DETAILED_REGEX = Regex("""(?i)\b(detailed|comprehensive|in\s+detail|detail\s+mein|breakdown|thorough)\b""")
    private val FOCUS_SECTION_PATTERNS = listOf(
        Regex("""(?i)\bfocus(?:ing)?\s+on\s+(?:the\s+)?([a-z0-9 &_-]+?)(?:\s+(?:section|clause|part|chapter))?(?:[.,!?]|$)"""),
        Regex("""(?i)\bof\s+(?:the\s+)?([a-z0-9 &_-]+?)\s+(?:section|clause|part|chapter)\b"""),
        Regex("""(?i)\bfor\s+(?:the\s+)?([a-z0-9 &_-]+?)\s+(?:section|clause|part|chapter)\b"""),
        Regex("""(?i)\bsummari[sz]e\s+(?:the\s+)?([a-z0-9 &_-]+?)(?:\s+(?:section|clause|part))?\s+(?:in\s+detail|briefly)\b"""),
        Regex("""(?i)\b(?:gist|summary|saransh|recap)\s+(?:dedo|do|batao)\s+([a-z0-9 &_-]+?)\s+ka\b""")
    )
    private val GENERIC_WHOLE_DOC_PHRASES = setOf(
        "this document", "the document", "this file", "the file",
        "entire document", "whole document", "entire agreement", "whole agreement",
        "entire file", "whole file", "brief", "detailed"
    )

    private val REGEX_HINT_REGEX = Regex("""(?i)\b(regex|regular\s+expression)\b|\\[dDwWsS]""")
    private val SEARCH_QUERY_PATTERNS = listOf(
        Regex("""(?i)\bregex\s+(?:for|matching)\s+(.+)$"""),
        Regex("""(?i)\bexact\s+(?:matches?|occurrences?)\s+(?:for|of)\s+(.+)$"""),
        Regex("""(?i)\b(?:ctrl\s*\+?\s*f)\s+(?:for\s+)?(.+)$"""),
        Regex("""(?i)\b(?:how\s+many\s+times)\s+(.+?)(?:\s+(?:shows?\s+up|appears?|occurs?))?[?.!]*$"""),
        Regex("""(?i)\b(?:show\s+)?(?:every|all)\s+lines?\s+(?:with|containing)\s+(.+)$"""),
        Regex("""(?i)\b(?:any\s+)?mentions?\s+of\s+(.+)$"""),
        Regex("""(?i)\b(?:occurrences?|references?)\s+(?:of|to)\s+(.+)$"""),
        Regex("""(?i)\bsearch\s+(?:the\s+)?(?:document|doc|file|pdf)\s+for\s+(.+)$"""),
        Regex("""(?i)\bis\s+there\s+(?:any\s+)?(.+?)\s+mentioned\b"""),
        Regex("""(?i)\bcheck\s+(?:the\s+)?(.+?)\s+wording\b"""),
        Regex("""(?i)\bwhere\s+does\s+it\s+mention\s+(.+)$"""),
        Regex("""(?i)\b(?:check\s+for|look\s+up|locate|search\s+for|find|match)\s+(.+)$""")
    )
    private val SEARCH_LEADING_NOISE = Regex(
        """(?i)^(?:any\s+mention\s+of|mentions?\s+of|every\s+line\s+with|lines?\s+with|lines?\s+containing|how\s+many\s+times|occurrences?\s+of)\s+"""
    )
    private val SEARCH_TRAILING_NOISE = Regex(
        """(?i)\s+(?:shows?\s+up|appears?|in\s+(?:this|the)\s+(?:contract|document|doc|file|pdf))\s*[?.!]*$"""
    )

    fun extract(skill: SkillDefinition, prompt: String): Map<String, Any?> {
        val slots = linkedMapOf<String, Any?>()
        when (skill.id) {
            SkillRegistry.ID_RESIZE_COMPRESS_PHOTO -> extractResizeCompress(prompt, slots)
            SkillRegistry.ID_PASSPORT_PHOTO -> extractPassport(prompt, slots)
            SkillRegistry.ID_RECOLOR_GARMENT -> extractColor(prompt)?.let { slots["target_color"] = it.hex }
            SkillRegistry.ID_REMOVE_BACKGROUND -> extractColor(prompt)?.let { slots["replacement_color"] = it.hex }
            SkillRegistry.ID_INPAINT_BLEMISH -> extractBoundingBox(prompt)?.let { slots["bounding_box"] = it }
            SkillRegistry.ID_SUMMARIZE_DOCUMENT -> extractSummarize(prompt, slots)
            SkillRegistry.ID_SEARCH_DOCUMENT -> extractSearch(prompt, slots)
            SkillRegistry.ID_SMART_PATCH -> extractSmartPatch(prompt, slots)
        }
        return slots
    }

    private fun extractResizeCompress(prompt: String, slots: MutableMap<String, Any?>) {
        PAIR_DIM_REGEX.find(prompt)?.let { match ->
            val parsed = DimensionParser.parse(match.value.trim())
            if (parsed is DimensionParseResult.Size) {
                slots["width"] = "${parsed.value.widthPx}px"
                slots["height"] = "${parsed.value.heightPx}px"
            }
        }
        RATIO_REGEX.find(prompt)?.let { match ->
            val parsed = DimensionParser.parse(match.value.trim())
            if (parsed is DimensionParseResult.Ratio) {
                slots["aspect_ratio"] = "${parsed.value.width}:${parsed.value.height}"
            }
        }
        when (val size = FileSizeParser.parse(prompt)) {
            is FileSizeParseResult.Max -> slots["max_kb"] = size.maxKb
            is FileSizeParseResult.Range -> {
                slots["min_kb"] = size.minKb
                slots["max_kb"] = size.maxKb
            }
            is FileSizeParseResult.Ambiguous, is FileSizeParseResult.Invalid -> Unit
        }
        extractBackgroundColor(prompt)?.let { slots["background_color"] = it.hex }
        val lower = prompt.lowercase()
        when {
            Regex("""\bstretch\b""").containsMatchIn(lower) -> slots["fit_mode"] = FitMode.STRETCH.wireName
            PAD_CUE_REGEX.containsMatchIn(lower) -> {
                slots["fit_mode"] = FitMode.PAD.wireName
                val padColor = extractColorAfterCue(prompt, PAD_CUE_REGEX) ?: extractColor(prompt)
                padColor?.let { slots["pad_color"] = it.hex }
            }
            Regex("""\bcrop\b""").containsMatchIn(lower) -> slots["fit_mode"] = FitMode.CROP_TO_FILL.wireName
        }
    }

    private fun extractPassport(prompt: String, slots: MutableMap<String, Any?>) {
        extractPreset(prompt)?.let { presetId ->
            slots["preset_id"] = presetId
        }
        extractBackgroundColor(prompt)?.let { color ->
            slots["background_color"] = color.hex
        } ?: extractColor(prompt)?.let { color ->
            slots["background_color"] = color.hex
        }
        PAIR_DIM_REGEX.find(prompt)?.let { match ->
            val parsed = DimensionParser.parse(match.value.trim())
            if (parsed is DimensionParseResult.Size) {
                slots["width"] = "${parsed.value.widthPx}px"
                slots["height"] = "${parsed.value.heightPx}px"
            }
        }
        when (val size = FileSizeParser.parse(prompt)) {
            is FileSizeParseResult.Max -> slots["max_kb"] = size.maxKb
            is FileSizeParseResult.Range -> slots["max_kb"] = size.maxKb
            is FileSizeParseResult.Ambiguous, is FileSizeParseResult.Invalid -> Unit
        }
    }

    private fun extractSummarize(prompt: String, slots: MutableMap<String, Any?>) {
        slots["depth"] = if (DETAILED_REGEX.containsMatchIn(prompt)) "detailed" else "brief"
        extractFocusSection(prompt)?.let { slots["focus_section"] = it }
        extractPageRange(prompt)?.let { slots["page_range"] = it }
    }

    private fun extractSearch(prompt: String, slots: MutableMap<String, Any?>) {
        val searchType = if (REGEX_HINT_REGEX.containsMatchIn(prompt)) "regex" else "exact"
        slots["search_type"] = searchType
        extractSearchQuery(prompt)?.let { slots["query"] = it }
    }

    private fun extractSmartPatch(prompt: String, slots: MutableMap<String, Any?>) {
        extractParagraphNumber(prompt)?.let { slots["target_paragraph"] = it }
        extractPageNumber(prompt)?.let { slots["page"] = it }
        extractReplacementText(prompt)?.let { slots["replacement_text"] = it }
    }

    fun extractBackgroundColor(prompt: String): ColorLookupResult.Found? {
        if (!BACKGROUND_CUE_REGEX.containsMatchIn(prompt)) return null
        COLOR_AFTER_BG_REGEX.find(prompt)?.let { match ->
            extractColor(match.groupValues[1])?.let { return it }
        }
        COLOR_BEFORE_BG_REGEX.find(prompt)?.let { match ->
            extractColor(match.groupValues[1])?.let { return it }
        }
        return null
    }

    fun extractExplicitDimensions(prompt: String): DimensionParseResult.Size? =
        PAIR_DIM_REGEX.find(prompt)?.let { DimensionParser.parse(it.value.trim()) as? DimensionParseResult.Size }

    fun extractAspectRatio(prompt: String): DimensionParseResult.Ratio? =
        RATIO_REGEX.find(prompt)?.let { DimensionParser.parse(it.value.trim()) as? DimensionParseResult.Ratio }

    fun findUnusedSignals(
        skill: SkillDefinition,
        prompt: String,
        extractedSlots: Map<String, Any?>
    ): Map<String, String> {
        val supported = skill.slots.map { it.name }.toSet()
        val unused = linkedMapOf<String, String>()

        val dim = extractExplicitDimensions(prompt)
        if (dim != null && ("width" !in supported || "height" !in supported)) {
            unused["size"] = "${dim.value.widthPx}x${dim.value.heightPx}px"
        }

        val ratio = extractAspectRatio(prompt)
        if (ratio != null && "aspect_ratio" !in supported) {
            unused["aspect_ratio"] = "${ratio.value.width}:${ratio.value.height}"
        }

        when (val size = FileSizeParser.parse(prompt)) {
            is FileSizeParseResult.Max -> {
                if ("max_kb" !in supported) unused["max_kb"] = "${size.maxKb} KB"
            }
            is FileSizeParseResult.Range -> {
                if ("max_kb" !in supported) unused["max_kb"] = "${size.minKb}-${size.maxKb} KB"
            }
            is FileSizeParseResult.Ambiguous, is FileSizeParseResult.Invalid -> Unit
        }

        val bgColor = extractBackgroundColor(prompt)
        val skillAcceptsBg = "background_color" in supported || "replacement_color" in supported
        if (bgColor != null && !skillAcceptsBg) {
            unused["background_color"] = bgColor.hex
        } else if (bgColor == null) {
            val anyColor = extractColor(prompt)
            val colorConsumed = extractedSlots.entries.any { (key, value) ->
                value == anyColor?.hex && key in setOf("target_color", "replacement_color", "background_color", "pad_color")
            }
            if (anyColor != null && !colorConsumed &&
                skill.slots.none { it.name in setOf("target_color", "replacement_color", "background_color", "pad_color") }
            ) {
                unused["color"] = anyColor.hex
            }
        }

        return unused
    }

    private fun extractColorAfterCue(prompt: String, cueRegex: Regex): ColorLookupResult.Found? {
        val match = cueRegex.find(prompt) ?: return null
        val tail = prompt.substring(match.range.last + 1)
        return extractColor(tail)
    }

    fun extractColor(prompt: String): ColorLookupResult.Found? {
        // When phrasing says "X instead of Y", match the target color before "instead of".
        val targetSlice = prompt.substringBefore("instead of", missingDelimiterValue = prompt)
            .substringBefore("INSTEAD OF", missingDelimiterValue = prompt)

        HEX_COLOR_REGEX.find(targetSlice)?.let { match ->
            val resolved = ColorTable.resolve(match.value)
            if (resolved is ColorLookupResult.Found) return resolved
        }

        val normalized = targetSlice.lowercase().replace(Regex("\\s+"), " ")
        for (colorName in COLOR_NAMES_BY_LENGTH) {
            val pattern = Regex("""(?<!\w)${Regex.escape(colorName)}(?!\w)""")
            if (pattern.containsMatchIn(normalized)) {
                val resolved = ColorTable.resolve(colorName)
                if (resolved is ColorLookupResult.Found) return resolved
            }
        }
        return null
    }

    fun extractPreset(prompt: String): String? {
        val normalized = prompt.lowercase().replace(Regex("\\s+"), " ")
        for ((alias, presetId) in PRESET_ALIASES_BY_LENGTH) {
            val pattern = Regex("""(?<!\w)${Regex.escape(alias)}(?!\w)""")
            if (pattern.containsMatchIn(normalized)) {
                return presetId
            }
        }
        return null
    }

    fun extractBoundingBox(prompt: String): List<Int>? {
        XY_COORDS_REGEX.find(prompt)?.let { match ->
            return (1..4).mapNotNull { match.groupValues[it].toIntOrNull() }.takeIf { it.size == 4 }
        }
        FOUR_NUM_BOX_REGEX.find(prompt)?.let { match ->
            val bracketGroup = (1..4).mapNotNull { match.groupValues[it].toIntOrNull() }
            if (bracketGroup.size == 4) return bracketGroup
            val keywordGroup = (5..8).mapNotNull { match.groupValues[it].toIntOrNull() }
            if (keywordGroup.size == 4) return keywordGroup
            val commaGroup = (9..12).mapNotNull { match.groupValues[it].toIntOrNull() }
            if (commaGroup.size == 4) return commaGroup
        }
        return null
    }

    fun extractParagraphNumber(prompt: String): Int? {
        PARAGRAPH_NUM_REGEX.find(prompt)?.let { return it.groupValues[1].toIntOrNull() }
        NUMERIC_ORDINAL_PARA_REGEX.find(prompt)?.let { return it.groupValues[1].toIntOrNull() }
        ORDINAL_PARA_REGEX.find(prompt)?.let { match ->
            return ORDINAL_WORDS[match.groupValues[1].lowercase()]
        }
        return null
    }

    fun isLastParagraphReference(prompt: String): Boolean = LAST_PARA_REGEX.containsMatchIn(prompt)

    fun extractPageNumber(prompt: String): Int? =
        PAGE_NUM_REGEX.find(prompt)?.groupValues?.get(1)?.toIntOrNull()

    fun extractPageRange(prompt: String): String? =
        PAGE_RANGE_REGEX.find(prompt)?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }
            ?: PAGE_NUM_REGEX.find(prompt)?.groupValues?.get(1)?.let { "$it-$it" }

    fun extractReplacementText(prompt: String): String? {
        QUOTED_REPLACEMENT_REGEX.find(prompt)?.let { match ->
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) return text
        }
        UNCLOSED_QUOTE_REPLACEMENT_REGEX.find(prompt)?.let { match ->
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) return text
        }
        COLON_REPLACEMENT_REGEX.find(prompt)?.let { match ->
            val text = match.groupValues[1].trim().removeSurrounding("\"")
            if (text.isNotEmpty()) return text
        }
        return null
    }

    fun extractFocusSection(prompt: String): String? {
        for (pattern in FOCUS_SECTION_PATTERNS) {
            val raw = pattern.find(prompt)?.groupValues?.get(1)?.trim()?.trimEnd('.', ',', '!', '?')
            if (raw.isNullOrBlank()) continue
            if (raw.lowercase() in GENERIC_WHOLE_DOC_PHRASES) continue
            return raw
        }
        return null
    }

    fun extractSearchQuery(prompt: String): String? {
        for (pattern in SEARCH_QUERY_PATTERNS) {
            val candidate = pattern.find(prompt)?.groupValues?.get(1) ?: continue
            val cleaned = candidate
                .replace(SEARCH_LEADING_NOISE, "")
                .replace(SEARCH_TRAILING_NOISE, "")
                .trim()
                .trimEnd('?', '.', '!')
                .trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
            if (cleaned.isNotEmpty()) return cleaned
        }
        return null
    }
}
