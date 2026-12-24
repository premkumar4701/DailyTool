package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.UnsupportedCapability
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParser
import io.github.premkumar4701.dailytool.domain.skills.registry.table.UnsupportedCapabilityTable

object SkillPreRouter {

    const val DEFAULT_MIN_CLASSIFIER_CONFIDENCE = 0.6f

    private val BLEMISH_CORROBORATORS = listOf(
        "blemish", "pimple", "scratch", "dust", "erase", "clean up", "clean karo",
        "watermark", "daag", "nishan", "saaf"
    )
    private val GARMENT_CORROBORATORS = listOf(
        "recolor", "recolour", "dye", "garment", "shirt", "jacket", "blazer", "sweater", "coat",
        "kurta", "dress", "clothes", "kapde", "kapda", "rang"
    )
    private val BG_ACTION_CORROBORATORS = listOf(
        "remove", "replace", "change", "put", "set", "make", "add", "give", "badlo", "hatao"
    )
    private val VAGUE_SEARCH_QUERY_PREFIXES = listOf(
        "way to", "ways to", "thing", "problem", "issue", "this", "that", "it"
    )

    private data class SkillMatch(
        val skill: SkillDefinition,
        val longestKeyword: String,
        val matchCount: Int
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

        findUnsupportedMatch(prompt, textTokens)?.let { capability ->
            return RoutingResult.Unsupported(
                capability = capability,
                alternatives = capability.supportedAlternatives
            )
        }

        val matches = SkillRegistry.ACTION_SKILLS.mapNotNull { skill ->
            val strongHits = skill.allKeywords.filter { keyword ->
                TextNormalizer.containsPhrase(textTokens, keyword)
            }
            val weakHits = if (strongHits.isEmpty()) {
                skill.weakKeywords.filter { keyword ->
                    TextNormalizer.containsPhrase(textTokens, keyword) &&
                        isWeakKeywordCorroborated(skill, prompt, textTokens, fileType)
                }
            } else {
                emptyList()
            }
            val hitKeywords = strongHits + weakHits
            if (hitKeywords.isEmpty()) {
                null
            } else {
                val longest = hitKeywords.maxBy { TextNormalizer.normalize(it).length }
                SkillMatch(skill = skill, longestKeyword = longest, matchCount = hitKeywords.size)
            }
        }

        if (matches.isEmpty()) {
            val resizeSlots = SlotExtractor.extract(SkillRegistry.RESIZE_COMPRESS_PHOTO, prompt)
            val hasExplicitResizeSpec = resizeSlots.containsKey("width") ||
                resizeSlots.containsKey("height") ||
                resizeSlots.containsKey("aspect_ratio") ||
                resizeSlots.containsKey("max_kb")
            if (hasExplicitResizeSpec) {
                if (!isSupportedForFileKind(SkillRegistry.RESIZE_COMPRESS_PHOTO, fileType)) {
                    return fileKindMismatch(SkillRegistry.RESIZE_COMPRESS_PHOTO, fileType)
                }
                return evaluateWithUnusedCheck(
                    skill = SkillRegistry.RESIZE_COMPRESS_PHOTO,
                    prompt = prompt,
                    extractedSlots = resizeSlots,
                    matchedKeyword = "explicit_spec"
                )
            }
            return handleNoMatch(prompt, normalizedText, fileType, intentClassifier, minClassifierConfidence)
        }

        val maxLen = matches.maxOf { TextNormalizer.normalize(it.longestKeyword).length }
        val topMatches = matches.filter { TextNormalizer.normalize(it.longestKeyword).length == maxLen }

        val winner = if (topMatches.size == 1) {
            topMatches.first()
        } else {
            val maxCount = topMatches.maxOf { it.matchCount }
            val byCount = topMatches.filter { it.matchCount == maxCount }
            if (byCount.size == 1) {
                byCount.first()
            } else {
                return RoutingResult.NeedClarification(
                    question = "Which action would you like to perform?",
                    options = byCount.map { it.skill.displayName }
                )
            }
        }

        if (!isSupportedForFileKind(winner.skill, fileType)) {
            return fileKindMismatch(winner.skill, fileType)
        }

        // Explicit specs beat presets: passport-like commands with size/ratio/KB but no country route to resize/compress.
        if (winner.skill.id == SkillRegistry.ID_PASSPORT_PHOTO) {
            val passportSlots = SlotExtractor.extract(winner.skill, prompt)
            if (passportSlots["preset_id"] == null) {
                val resizeSlots = SlotExtractor.extract(SkillRegistry.RESIZE_COMPRESS_PHOTO, prompt)
                val hasExplicitSpec = resizeSlots.containsKey("width") ||
                    resizeSlots.containsKey("height") ||
                    resizeSlots.containsKey("aspect_ratio") ||
                    resizeSlots.containsKey("max_kb")
                if (hasExplicitSpec) {
                    return evaluateWithUnusedCheck(
                        skill = SkillRegistry.RESIZE_COMPRESS_PHOTO,
                        prompt = prompt,
                        extractedSlots = resizeSlots,
                        matchedKeyword = winner.longestKeyword
                    )
                }
            }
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
            return chipClarification(fileType, "I'm not sure which action you want. Choose an option:")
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

    private fun chipClarification(fileType: FileKind, question: String): RoutingResult.NeedClarification {
        val actions = SuggestedActions.forFileType(fileType)
        return RoutingResult.NeedClarification(
            question = question,
            options = actions.map { it.label },
            suggestedActions = actions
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
        fileType: FileKind
    ): Boolean = when (skill.id) {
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

    private fun findUnsupportedMatch(rawPrompt: String, textTokens: List<String>): UnsupportedCapability? {
        val isFileSizeRange = FileSizeParser.parse(rawPrompt) is FileSizeParseResult.Range
        var best: Pair<UnsupportedCapability, Int>? = null

        for (capability in UnsupportedCapabilityTable.ALL) {
            val triggers = capability.triggersEn + capability.triggersHinglish
            for (trigger in triggers) {
                val triggerTokens = TextNormalizer.normalizeToTokens(trigger)
                if (triggerTokens.isEmpty()) continue
                if (capability.id == "amount_range_search" && triggerTokens == listOf("between") && isFileSizeRange) {
                    continue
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
