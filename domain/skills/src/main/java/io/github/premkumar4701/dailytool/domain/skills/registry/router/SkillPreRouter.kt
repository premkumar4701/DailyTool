package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SuggestedAction
import io.github.premkumar4701.dailytool.domain.skills.registry.model.UnsupportedCapability
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParser
import io.github.premkumar4701.dailytool.domain.skills.registry.table.UnsupportedCapabilityTable

object SkillPreRouter {

    const val DEFAULT_MIN_CLASSIFIER_CONFIDENCE = 0.6f

    private val BLEMISH_CORROBORATORS = listOf(
        "blemish", "pimple", "scratch", "speck", "stain", "mole", "scar", "dust",
        "erase", "clean up", "clean karo", "wipe", "clear", "remove", "watermark",
        "daag", "nishan", "saaf", "dabba", "mitao", "hatao"
    )
    private val GARMENT_CORROBORATORS = listOf(
        "recolor", "recolour", "dye", "garment", "shirt", "hoodie", "hoody", "sweatshirt",
        "pullover", "jacket", "blazer", "sweater", "coat", "kurta", "kurti", "saree", "sari",
        "dress", "clothes", "kapde", "kapda", "rang"
    )
    private val BG_ACTION_CORROBORATORS = listOf(
        "remove", "replace", "change", "put", "set", "make", "add", "give", "badlo", "hatao"
    )
    private val PASSPORT_CORROBORATORS = listOf(
        "photo", "pic", "picture", "headshot", "portrait", "visa", "passport", "id"
    )
    private val VAGUE_SEARCH_QUERY_PREFIXES = listOf(
        "way to", "ways to", "thing", "problem", "issue", "this", "that", "it"
    )
    private val BOX_VERB_CORROBORATORS = listOf(
        "remove", "erase", "clean", "wipe", "clear", "hatao", "mitao", "saaf", "dabba"
    )
    private val AMOUNT_MARKERS = Regex(
        """(?i)(?:₹|\$|\b(?:rs|inr|usd|eur|gbp|amount|amounts|price|prices|invoice|cost|salary|value|greater\s+than|less\s+than|more\s+than)\b)"""
    )
    private val STRONG_PASSPORT_CUES = listOf(
        "portal", "embassy", "consulate", "govt", "government", "visa", "passport", "biometric", "id photo", "id pic", "id picture"
    )
    private val EXPLICIT_RESIZE_VERBS = listOf(
        "resize", "compress", "shrink", "scale", "reduce"
    )
    private val STRONG_PASSPORT_IDENTITY_CUES = listOf(
        "passport", "visa", "embassy", "consulate", "biometric"
    )
    private val WEAK_PASSPORT_CONTEXT_CUES = setOf(
        "portal", "application", "govt", "government", "govt portal", "government portal"
    )

    private data class SkillMatch(
        val skill: SkillDefinition,
        val longestKeyword: String,
        val matchCount: Int,
        val allHitsAreWeakContext: Boolean = false
    )

    fun route(
        rawPrompt: String,
        fileType: FileKind = FileKind.UNKNOWN,
        intentClassifier: IntentClassifier? = null,
        minClassifierConfidence: Float = DEFAULT_MIN_CLASSIFIER_CONFIDENCE
    ): RoutingResult {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) {
            return chipClarification(fileType, "What would you like to do with this file?")
        }

        val textTokens = TextNormalizer.normalizeToTokens(prompt)
        if (textTokens.isEmpty()) {
            return chipClarification(fileType, "What would you like to do with this file?")
        }
        val normalizedText = textTokens.joinToString(" ")

        // Parse dimensions and file sizes BEFORE unsupported checks so "300 kb se kam" is not mistaken for amount range.
        val parsedSize = FileSizeParser.parse(prompt)
        val hasDimensionOrSize = SlotExtractor.extractExplicitDimensions(prompt) != null ||
            SlotExtractor.extractAspectRatio(prompt) != null ||
            parsedSize is FileSizeParseResult.Max ||
            parsedSize is FileSizeParseResult.Range

        findUnsupportedMatch(prompt, textTokens, fileType, parsedSize, hasDimensionOrSize)?.let { capability ->
            return RoutingResult.Unsupported(
                capability = capability,
                alternatives = capability.supportedAlternatives
            )
        }

        // Four coordinates (or x1= y1= x2= y2=) plus a remove/erase/clean verb routes to blemish inpainting.
        val extractedBox = SlotExtractor.extractBoundingBox(prompt)
        if (extractedBox != null &&
            fileType != FileKind.DOCUMENT &&
            BOX_VERB_CORROBORATORS.any { TextNormalizer.containsPhrase(textTokens, it) }
        ) {
            return evaluateWithUnusedCheck(
                skill = SkillRegistry.INPAINT_BLEMISH,
                prompt = prompt,
                extractedSlots = mapOf("bounding_box" to extractedBox),
                matchedKeyword = "box+verb"
            )
        }

        val matches = SkillRegistry.ACTION_SKILLS.mapNotNull { skill ->
            val strongHits = skill.allKeywords.filter { keyword ->
                TextNormalizer.containsPhrase(textTokens, keyword)
            }
            val weakHits = if (strongHits.isEmpty()) {
                skill.weakKeywords.filter { keyword ->
                    TextNormalizer.containsPhrase(textTokens, keyword) &&
                        isWeakKeywordCorroborated(skill, prompt, textTokens, fileType, hasDimensionOrSize)
                }
            } else {
                emptyList()
            }
            val hitKeywords = strongHits + weakHits
            if (hitKeywords.isEmpty()) {
                null
            } else {
                val longest = hitKeywords.maxBy { TextNormalizer.normalize(it).length }
                val weakOnlyPassport = skill.id == SkillRegistry.ID_PASSPORT_PHOTO &&
                    hitKeywords.all { it in WEAK_PASSPORT_CONTEXT_CUES }
                SkillMatch(
                    skill = skill,
                    longestKeyword = longest,
                    matchCount = hitKeywords.size,
                    allHitsAreWeakContext = weakOnlyPassport
                )
            }
        }

        // Explicit resize/compress verbs outrank weak passport context cues unless a preset or strong identity cue is present.
        val hasExplicitResizeVerb = EXPLICIT_RESIZE_VERBS.any { TextNormalizer.containsPhrase(textTokens, it) }
        val hasPresetOrStrongPassport = SlotExtractor.extractPreset(prompt) != null ||
            STRONG_PASSPORT_IDENTITY_CUES.any { TextNormalizer.containsPhrase(textTokens, it) }
        val effectiveMatches = if (
            hasExplicitResizeVerb &&
            !hasPresetOrStrongPassport &&
            matches.any { it.skill.id == SkillRegistry.ID_RESIZE_COMPRESS_PHOTO }
        ) {
            matches.filterNot { it.allHitsAreWeakContext }
        } else {
            matches
        }

        if (effectiveMatches.isEmpty()) {
            val resizeSlots = SlotExtractor.extract(SkillRegistry.RESIZE_COMPRESS_PHOTO, prompt)
            val hasExplicitResizeSpec = resizeSlots.containsKey("width") ||
                resizeSlots.containsKey("height") ||
                resizeSlots.containsKey("aspect_ratio") ||
                resizeSlots.containsKey("max_kb")
            if (hasExplicitResizeSpec) {
                if (!isSupportedForFileKind(SkillRegistry.RESIZE_COMPRESS_PHOTO, fileType)) {
                    return fileKindMismatch(SkillRegistry.RESIZE_COMPRESS_PHOTO, fileType)
                }
                if (intentClassifier != null) {
                    return handleNoMatch(prompt, normalizedText, fileType, intentClassifier, minClassifierConfidence)
                }
                return explicitSpecConfirmation(resizeSlots)
            }
            return handleNoMatch(prompt, normalizedText, fileType, intentClassifier, minClassifierConfidence)
        }

        val maxLen = effectiveMatches.maxOf { TextNormalizer.normalize(it.longestKeyword).length }
        val topMatches = effectiveMatches.filter { TextNormalizer.normalize(it.longestKeyword).length == maxLen }

        val winner = if (topMatches.size == 1) {
            topMatches.first()
        } else {
            val maxCount = topMatches.maxOf { it.matchCount }
            val byCount = topMatches.filter { it.matchCount == maxCount }
            if (byCount.size == 1) {
                byCount.first()
            } else {
                val actions = byCount.map { SuggestedAction(it.skill.id, it.skill.displayName) }
                return RoutingResult.NeedClarification(
                    question = "Which action would you like to perform?",
                    options = actions.map { it.label },
                    suggestedActions = actions
                )
            }
        }

        if (!isSupportedForFileKind(winner.skill, fileType)) {
            return fileKindMismatch(winner.skill, fileType)
        }

        // Passport-like cues always stay on skill_create_passport_photo (never downgrade to generic resize).
        if (winner.skill.id == SkillRegistry.ID_PASSPORT_PHOTO) {
            val passportSlots = SlotExtractor.extract(winner.skill, prompt)
            return evaluateWithUnusedCheck(
                skill = winner.skill,
                prompt = prompt,
                extractedSlots = passportSlots,
                matchedKeyword = winner.longestKeyword
            )
        }

        val extractedSlots = SlotExtractor.extract(winner.skill, prompt)
        return evaluateWithUnusedCheck(
            skill = winner.skill,
            prompt = prompt,
            extractedSlots = extractedSlots,
            matchedKeyword = winner.longestKeyword
        )
    }

    private fun explicitSpecConfirmation(resizeSlots: Map<String, Any?>): RoutingResult.NeedClarification {
        val parts = mutableListOf<String>()
        val w = resizeSlots["width"] as? String
        val h = resizeSlots["height"] as? String
        val ratio = resizeSlots["aspect_ratio"] as? String
        val maxKb = resizeSlots["max_kb"] as? Int
        when {
            w != null && h != null -> parts += "to ${w.removeSuffix("px")}x${h.removeSuffix("px")}"
            ratio != null -> parts += "to $ratio"
        }
        if (maxKb != null) {
            parts += "under $maxKb KB"
        }
        val resizeLabel = if (parts.isEmpty()) "Resize / Compress" else "Resize ${parts.joinToString(", ")}"
        val passportLabel = "Make a passport photo"
        val actions = listOf(
            SuggestedAction(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, resizeLabel),
            SuggestedAction(SkillRegistry.ID_PASSPORT_PHOTO, passportLabel)
        )
        return RoutingResult.NeedClarification(
            question = "Do you want to resize/compress or make a passport photo?",
            options = actions.map { it.label },
            partialSlots = resizeSlots,
            suggestedActions = actions
        )
    }

    private fun evaluateWithUnusedCheck(
        skill: SkillDefinition,
        prompt: String,
        extractedSlots: Map<String, Any?>,
        matchedKeyword: String
    ): RoutingResult {
        val gateResult = SlotCompletenessGate.evaluate(
            skill = skill,
            extractedSlots = extractedSlots,
            matchedKeyword = matchedKeyword
        )
        if (gateResult !is RoutingResult.Dispatch) return gateResult

        val unused = SlotExtractor.findUnusedSignals(skill, prompt, gateResult.slots)
        if (unused.isEmpty()) return gateResult

        val ignoredSummary = unused.entries.joinToString(", ") { "${it.key}=${it.value}" }
        return RoutingResult.NeedClarification(
            question = "${skill.displayName} cannot apply: $ignoredSummary. What would you like to do?",
            options = listOf("Run ${skill.displayName} without them", "Cancel"),
            skillId = skill.id,
            missingSlots = unused.keys.toList(),
            partialSlots = gateResult.slots
        )
    }

    private fun handleNoMatch(
        rawPrompt: String,
        normalizedText: String,
        fileType: FileKind,
        intentClassifier: IntentClassifier?,
        minClassifierConfidence: Float
    ): RoutingResult {
        if (intentClassifier == null) {
            return chipClarification(
                fileType = fileType,
                question = "I'm not sure which action you want. Choose an option:",
                isNoMatchFallback = true
            )
        }

        val prediction = intentClassifier.classify(normalizedText)
        if (prediction.confidence < minClassifierConfidence) {
            return RoutingResult.NoConfidentMatch(
                reason = "Classifier confidence ${prediction.confidence} below threshold $minClassifierConfidence",
                fallbackPrediction = prediction
            )
        }

        if (prediction.skillId == SkillRegistry.ID_ASK_CLARIFICATION) {
            val optionLabels = prediction.alternatives.mapNotNull { alt ->
                SkillRegistry.findById(alt.skillId)?.displayName ?: alt.skillId
            }
            return RoutingResult.NeedClarification(
                question = "Which action would you like to perform?",
                options = optionLabels
            )
        }

        val targetSkill = SkillRegistry.findById(prediction.skillId)
        if (targetSkill == null || targetSkill.id == SkillRegistry.ID_UNSUPPORTED) {
            return RoutingResult.NoConfidentMatch(
                reason = "Classifier returned non-action skill '${prediction.skillId}'",
                fallbackPrediction = prediction
            )
        }

        val extracted = SlotExtractor.extract(targetSkill, rawPrompt)
        return SlotCompletenessGate.evaluate(
            skill = targetSkill,
            extractedSlots = extracted,
            matchedKeyword = "classifier:${prediction.skillId}"
        )
    }

    private fun chipClarification(
        fileType: FileKind,
        question: String,
        isNoMatchFallback: Boolean = false
    ): RoutingResult.NeedClarification {
        val actions = SuggestedActions.forFileType(fileType)
        return RoutingResult.NeedClarification(
            question = question,
            options = actions.map { it.label },
            suggestedActions = actions,
            isNoMatchFallback = isNoMatchFallback
        )
    }

    private fun isSupportedForFileKind(skill: SkillDefinition, fileType: FileKind): Boolean =
        fileType == FileKind.UNKNOWN || skill.supportedFileKinds.isEmpty() || fileType in skill.supportedFileKinds

    private fun fileKindMismatch(skill: SkillDefinition, fileType: FileKind): RoutingResult.NeedClarification {
        val actions = SuggestedActions.forFileType(fileType)
        val expectedLabel = skill.supportedFileKinds.joinToString("/") { it.name.lowercase() }
        val actualLabel = fileType.name.lowercase()
        return RoutingResult.NeedClarification(
            question = "${skill.displayName} works on $expectedLabel files, not $actualLabel files. Choose an action for this $actualLabel:",
            options = actions.map { it.label },
            suggestedActions = actions
        )
    }

    private fun isWeakKeywordCorroborated(
        skill: SkillDefinition,
        rawPrompt: String,
        textTokens: List<String>,
        fileType: FileKind,
        hasDimensionOrSize: Boolean
    ): Boolean = when (skill.id) {
        SkillRegistry.ID_PASSPORT_PHOTO -> {
            SlotExtractor.extractPreset(rawPrompt) != null ||
                hasDimensionOrSize ||
                PASSPORT_CORROBORATORS.any { TextNormalizer.containsPhrase(textTokens, it) } ||
                STRONG_PASSPORT_CUES.any { TextNormalizer.containsPhrase(textTokens, it) }
        }
        SkillRegistry.ID_RESIZE_COMPRESS_PHOTO -> {
            val slots = SlotExtractor.extract(skill, rawPrompt)
            slots.containsKey("width") ||
                slots.containsKey("height") ||
                slots.containsKey("aspect_ratio") ||
                slots.containsKey("max_kb")
        }
        SkillRegistry.ID_RECOLOR_GARMENT -> {
            SlotExtractor.extractColor(rawPrompt) != null ||
                GARMENT_CORROBORATORS.any { TextNormalizer.containsPhrase(textTokens, it) }
        }
        SkillRegistry.ID_REMOVE_BACKGROUND -> {
            SlotExtractor.extractColor(rawPrompt) != null ||
                BG_ACTION_CORROBORATORS.any { TextNormalizer.containsPhrase(textTokens, it) }
        }
        SkillRegistry.ID_SEARCH_DOCUMENT -> {
            if (fileType == FileKind.IMAGE) {
                false
            } else {
                val query = SlotExtractor.extractSearchQuery(rawPrompt)?.trim()?.lowercase()
                !query.isNullOrBlank() &&
                    VAGUE_SEARCH_QUERY_PREFIXES.none { query == it || query.startsWith("$it ") }
            }
        }
        SkillRegistry.ID_INPAINT_BLEMISH -> {
            SlotExtractor.extractBoundingBox(rawPrompt) != null ||
                BLEMISH_CORROBORATORS.any { TextNormalizer.containsPhrase(textTokens, it) }
        }
        else -> false
    }

    private fun findUnsupportedMatch(
        rawPrompt: String,
        textTokens: List<String>,
        fileType: FileKind,
        parsedSize: FileSizeParseResult,
        hasDimensionOrSize: Boolean
    ): UnsupportedCapability? {
        val isFileSizeSpec = parsedSize is FileSizeParseResult.Max || parsedSize is FileSizeParseResult.Range
        val hasAmountMarker = AMOUNT_MARKERS.containsMatchIn(rawPrompt)
        var best: Pair<UnsupportedCapability, Int>? = null

        for (capability in UnsupportedCapabilityTable.ALL) {
            if (capability.id == "translate") {
                // Only reject translation when a file is attached and the user asks to translate it.
                // Chat reply-language directives ("answer in Tamil", "reply in Hindi") go to chat.
                if (fileType == FileKind.UNKNOWN || ReplyLanguageDetector.detectRequestedLanguage(rawPrompt) != null) {
                    continue
                }
            }
            val triggers = capability.triggersEn + capability.triggersHinglish
            for (trigger in triggers) {
                val triggerTokens = TextNormalizer.normalizeToTokens(trigger)
                if (triggerTokens.isEmpty()) continue
                if (capability.id == "amount_range_search") {
                    if (isFileSizeSpec && !hasAmountMarker) continue
                    if (hasDimensionOrSize && !hasAmountMarker) continue
                    if (triggerTokens.any { it == "kam" || it == "zyada" || it == "between" || it == "above" || it == "below" } && !hasAmountMarker) {
                        continue
                    }
                }
                if (TextNormalizer.containsPhrase(textTokens, trigger)) {
                    val triggerLen = triggerTokens.joinToString(" ").length
                    if (best == null || triggerLen > best.second) {
                        best = capability to triggerLen
                    }
                }
            }
        }
        return best?.first
    }
}
