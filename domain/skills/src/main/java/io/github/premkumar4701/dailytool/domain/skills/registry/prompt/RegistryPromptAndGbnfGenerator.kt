package io.github.premkumar4701.dailytool.domain.skills.registry.prompt

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.GeneratedPromptBundle
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillCategory
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotType
import java.security.MessageDigest
import kotlin.math.ceil

object RegistryPromptAndGbnfGenerator {

    private const val CHARS_PER_TOKEN_ESTIMATE = 4.0

    fun generate(skills: List<SkillDefinition> = SkillRegistry.ALL_SKILLS): GeneratedPromptBundle {
        val prompt = generateSystemPrompt(skills)
        val gbnf = generateToolCallGbnf(skills)
        val classificationGbnf = generateClassificationGbnf(skills)
        return GeneratedPromptBundle(
            systemPrompt = prompt,
            grammarGbnf = gbnf,
            classificationGbnf = classificationGbnf,
            promptSha256 = sha256Hex(prompt),
            promptCharCount = prompt.length,
            estimatedTokens = estimateTokens(prompt),
            grammarBytes = gbnf.toByteArray(Charsets.UTF_8).size,
            classificationGrammarBytes = classificationGbnf.toByteArray(Charsets.UTF_8).size
        )
    }

    fun generateSystemPrompt(skills: List<SkillDefinition> = SkillRegistry.ALL_SKILLS): String {
        val ordered = canonicalOrder(skills)
        val lines = mutableListOf(
            "You are an offline Android image/document orchestrator.",
            "Output ONLY one JSON object. No prose or markdown.",
            "Rules:",
            "- Emit only listed optional/free-text fields and preset_id. Kotlin extracts all numbers, sizes, and colors.",
            "- For vague requests, call ${SkillRegistry.ID_ASK_CLARIFICATION} (2-4 options).",
            "- For requests outside these skills, call ${SkillRegistry.ID_UNSUPPORTED} (reason + supported_alternatives).",
            "",
            "[SKILLS]"
        )

        for (skill in ordered) {
            val visibleSlots = visibleSlotsOrdered(skill)
            val sig = if (visibleSlots.isEmpty()) {
                ""
            } else {
                visibleSlots.joinToString(", ") { formatSlotSignature(skill, it) }
            }
            lines += "- ${skill.id}($sig): ${skill.description}"
        }

        val examples = ordered.mapNotNull { skill -> skill.promptExample?.let { skill to it } }
        if (examples.isNotEmpty()) {
            lines += ""
            lines += "[EXAMPLES]"
            for ((skill, ex) in examples) {
                lines += "U: \"${escapeJson(ex.userPrompt)}\""
                lines += "A: ${formatExampleJson(skill, ex.parameters)}"
            }
        }

        return lines.joinToString("\n")
    }

    fun generateToolCallGbnf(skills: List<SkillDefinition> = SkillRegistry.ALL_SKILLS): String {
        val ordered = canonicalOrder(skills)
        val ruleNames = ordered.map { ruleNameFor(it.id) }
        val lines = mutableListOf<String>()
        val extraRules = linkedMapOf<String, String>()

        lines += "root ::= ${ruleNames.joinToString(" | ")}"
        lines += ""

        for (skill in ordered) {
            val ruleName = ruleNameFor(skill.id)
            val visibleSlots = visibleSlotsOrdered(skill)
            val paramsExpr = buildParamsGrammar(skill, visibleSlots, extraRules)
            lines += "$ruleName ::= \"{\" ws \"\\\"skill\\\":\" ws \"\\\"${escapeGbnf(skill.id)}\\\"\" ws \",\" ws \"\\\"parameters\\\":\" ws $paramsExpr \"}\" ws"
        }

        if (extraRules.isNotEmpty()) {
            lines += ""
            extraRules.forEach { (name, def) ->
                lines += "$name ::= $def"
            }
        }

        lines += ""
        lines += "string ::= \"\\\"\" ( [^\"\\\\\\x7F\\x00-\\x1F] | \"\\\\\" ([\"\\\\/bfnrt] | \"u\" [0-9a-fA-F]{4}) )* \"\\\"\" ws"
        lines += "ws ::= [ \\t\\n\\r]{0,4}"

        return lines.joinToString("\n")
    }

    fun generateClassificationGbnf(skills: List<SkillDefinition> = SkillRegistry.ALL_SKILLS): String {
        val actionIds = canonicalOrder(skills)
            .filter { it.category == SkillCategory.ACTION }
            .map { "\"${escapeGbnf(it.id)}\"" }
        val allChoices = actionIds + listOf("\"ask\"", "\"unsupported\"")
        return "root ::= ${allChoices.joinToString(" | ")}"
    }

    fun estimateTokens(text: String): Int = ceil(text.length / CHARS_PER_TOKEN_ESTIMATE).toInt()

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // Stable (category, id) ordering guarantees identical prompt hashes across runs and registry reordering.
    private fun canonicalOrder(skills: List<SkillDefinition>): List<SkillDefinition> =
        skills.sortedWith(compareBy({ if (it.category == SkillCategory.ACTION) 0 else 1 }, { it.id }))

    private fun visibleSlotsOrdered(skill: SkillDefinition): List<SlotDefinition> {
        val visible = skill.slots.filter { it.llmVisible }
        // Keep declared order on meta tools so tool_ask_clarification emits question before options.
        return if (skill.category == SkillCategory.META) visible else visible.sortedBy { it.name }
    }

    private fun buildParamsGrammar(
        skill: SkillDefinition,
        visibleSlots: List<SlotDefinition>,
        extraRules: MutableMap<String, String>
    ): String {
        if (visibleSlots.isEmpty()) {
            return "\"{\" ws \"}\" ws"
        }

        if (skill.category == SkillCategory.META) {
            val fields = visibleSlots.joinToString(" \",\" ws ") { slot ->
                val valueRule = valueRuleFor(skill, slot, extraRules)
                "\"\\\"${escapeGbnf(slot.name)}\\\":\" ws $valueRule"
            }
            return "\"{\" ws $fields \"}\" ws"
        }

        // Action skills expose optional free-text/preset slots only; allow empty `{}` or any ordered subset.
        val subsets = allNonEmptySubsets(visibleSlots)
        val alternatives = mutableListOf("\"{\" ws \"}\" ws")
        for (subset in subsets) {
            val fields = subset.joinToString(" \",\" ws ") { slot ->
                val valueRule = valueRuleFor(skill, slot, extraRules)
                "\"\\\"${escapeGbnf(slot.name)}\\\":\" ws $valueRule"
            }
            alternatives += "\"{\" ws $fields \"}\" ws"
        }
        return "(${alternatives.joinToString(" | ")})"
    }

    private fun valueRuleFor(
        skill: SkillDefinition,
        slot: SlotDefinition,
        extraRules: MutableMap<String, String>
    ): String = when (slot.type) {
        SlotType.ENUM, SlotType.PRESET_ID -> {
            val ruleName = "${ruleNameFor(skill.id)}-${ruleNameFor(slot.name)}-enum"
            val choices = slot.allowedValues.joinToString(" | ") { "\"\\\"${escapeGbnf(it)}\\\"\"" }
            extraRules[ruleName] = "($choices) ws"
            ruleName
        }
        SlotType.STRING_LIST -> {
            val min = (slot.minValue ?: 1).coerceAtLeast(1)
            val max = slot.maxValue
            val ruleName = "${ruleNameFor(skill.id)}-${ruleNameFor(slot.name)}-array"
            val head = List(min) { "string" }.joinToString(" \",\" ws ")
            val tail = when {
                max != null && max > min -> "(\",\" ws string){0,${max - min}}"
                max != null && max == min -> ""
                else -> "(\",\" ws string)*"
            }
            extraRules[ruleName] = "\"[\" ws $head ${tail.trim()} \"]\" ws".replace("  ", " ")
            ruleName
        }
        SlotType.STRING -> "string"
        else -> error("Non-text/non-preset slot ${skill.id}.${slot.name} (${slot.type}) must not be llmVisible")
    }

    private fun formatSlotSignature(skill: SkillDefinition, slot: SlotDefinition): String {
        val optionalMark = if (skill.category == SkillCategory.META && slot.required) "" else "?"
        val typeText = when (slot.type) {
            SlotType.ENUM, SlotType.PRESET_ID -> slot.allowedValues.joinToString("|") { "\"$it\"" }
            SlotType.STRING_LIST -> {
                val min = slot.minValue ?: 1
                val max = slot.maxValue
                if (max != null) "string[$min..$max]" else "string[>=$min]"
            }
            SlotType.STRING -> "string"
            else -> error("Non-text/non-preset slot ${skill.id}.${slot.name} (${slot.type}) must not be llmVisible")
        }
        return "${slot.name}$optionalMark: $typeText"
    }

    private fun formatExampleJson(skill: SkillDefinition, rawParams: Map<String, Any?>): String {
        val visibleOrder = visibleSlotsOrdered(skill).map { it.name }
        val paramsJson = visibleOrder
            .mapNotNull { name -> rawParams[name]?.let { name to it } }
            .joinToString(",") { (k, v) ->
                "\"${escapeJson(k)}\":${formatJsonValue(v)}"
            }
        return "{\"skill\":\"${escapeJson(skill.id)}\",\"parameters\":{$paramsJson}}"
    }

    private fun formatJsonValue(value: Any?): String = when (value) {
        is String -> "\"${escapeJson(value)}\""
        is List<*> -> "[${value.joinToString(",") { formatJsonValue(it) }}]"
        else -> error("Unsupported example parameter value type: $value")
    }

    private fun <T> allNonEmptySubsets(items: List<T>): List<List<T>> {
        val result = mutableListOf<List<T>>()
        val total = 1 shl items.size
        for (mask in 1 until total) {
            val subset = mutableListOf<T>()
            for (i in items.indices) {
                if ((mask and (1 shl i)) != 0) subset += items[i]
            }
            result += subset
        }
        return result
    }

    private fun ruleNameFor(id: String): String = id.lowercase().replace('_', '-')

    private fun escapeGbnf(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun escapeJson(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
