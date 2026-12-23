package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.UnsupportedCapability
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParseResult
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.FileSizeParser
import io.github.premkumar4701.dailytool.domain.skills.registry.table.UnsupportedCapabilityTable

object SkillPreRouter {

    private data class SkillMatch(
        val skill: SkillDefinition,
        val longestKeyword: String,
        val matchCount: Int
    )

    fun route(rawPrompt: String): RoutingResult {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) {
            return RoutingResult.NoConfidentMatch("Empty command")
        }

        val normalized = normalize(prompt)

        findUnsupportedMatch(prompt, normalized)?.let { capability ->
            return RoutingResult.Unsupported(
                capability = capability,
                alternatives = capability.supportedAlternatives
            )
        }

        val matches = SkillRegistry.ACTION_SKILLS.mapNotNull { skill ->
            val hitKeywords = skill.allKeywords.filter { keyword ->
                containsPhrase(normalized, normalize(keyword))
            }
            if (hitKeywords.isEmpty()) {
                null
            } else {
                val longest = hitKeywords.maxBy { it.length }
                SkillMatch(skill = skill, longestKeyword = longest, matchCount = hitKeywords.size)
            }
        }

        if (matches.isEmpty()) {
            return RoutingResult.NoConfidentMatch("No confident skill keyword match")
        }

        // Longest-match rule (SkillRegistry.ROUTING_MATCH_RULE == "longest_match").
        val maxLen = matches.maxOf { it.longestKeyword.length }
        val topMatches = matches.filter { it.longestKeyword.length == maxLen }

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

        val extractedSlots = SlotExtractor.extract(winner.skill, prompt)
        return SlotCompletenessGate.evaluate(
            skill = winner.skill,
            extractedSlots = extractedSlots,
            matchedKeyword = winner.longestKeyword
        )
    }

    private fun findUnsupportedMatch(rawPrompt: String, normalized: String): UnsupportedCapability? {
        val isFileSizeRange = FileSizeParser.parse(rawPrompt) is FileSizeParseResult.Range
        var best: Pair<UnsupportedCapability, Int>? = null

        for (capability in UnsupportedCapabilityTable.ALL) {
            val triggers = capability.triggersEn + capability.triggersHinglish
            for (trigger in triggers) {
                val normTrigger = normalize(trigger)
                if (normTrigger.isEmpty()) continue
                if (capability.id == "amount_range_search" && normTrigger == "between" && isFileSizeRange) {
                    continue
                }
                if (containsPhrase(normalized, normTrigger)) {
                    if (best == null || normTrigger.length > best.second) {
                        best = capability to normTrigger.length
                    }
                }
            }
        }
        return best?.first
    }

    private fun containsPhrase(normalizedText: String, normalizedPhrase: String): Boolean {
        val pattern = Regex("""(?<!\w)${Regex.escape(normalizedPhrase)}(?!\w)""")
        return pattern.containsMatchIn(normalizedText)
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()
}
