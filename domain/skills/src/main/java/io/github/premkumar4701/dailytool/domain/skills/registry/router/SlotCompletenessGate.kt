package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotDefinition
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotType
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable

object SlotCompletenessGate {

    fun evaluate(
        skill: SkillDefinition,
        extractedSlots: Map<String, Any?>,
        matchedKeyword: String
    ): RoutingResult {
        val merged = linkedMapOf<String, Any?>()
        merged.putAll(extractedSlots)

        for (slot in skill.optionalSlots) {
            if (!merged.containsKey(slot.name) || merged[slot.name] == null) {
                slot.defaultValue?.let { defaultVal ->
                    merged[slot.name] = parseDefaultValue(slot, defaultVal)
                }
            }
        }

        val missingRequired = skill.requiredSlots.filter { slot ->
            !isValidSlotValue(slot, merged[slot.name])
        }

        if (missingRequired.isNotEmpty()) {
            val first = missingRequired.first()
            return RoutingResult.NeedClarification(
                question = first.missingQuestion
                    ?: "Please provide ${missingRequired.joinToString(", ") { it.name }} for ${skill.displayName}.",
                options = optionsForSlot(first),
                skillId = skill.id,
                missingSlots = missingRequired.map { it.name },
                partialSlots = merged
            )
        }

        for (group in skill.anyOfRequiredSlotGroups) {
            val hasAny = group.any { slotName ->
                val value = merged[slotName]
                value != null && (value !is String || value.isNotBlank())
            }
            if (!hasAny) {
                val options = group
                    .mapNotNull { name -> skill.slots.find { it.name == name } }
                    .flatMap { optionsForSlot(it) }
                    .ifEmpty { group }
                return RoutingResult.NeedClarification(
                    question = "Please specify at least one of: ${group.joinToString(", ")}.",
                    options = options,
                    skillId = skill.id,
                    missingSlots = group,
                    partialSlots = merged
                )
            }
        }

        return RoutingResult.Dispatch(
            skillId = skill.id,
            slots = merged,
            matchedKeyword = matchedKeyword
        )
    }

    private fun isValidSlotValue(slot: SlotDefinition, value: Any?): Boolean {
        if (value == null) return false
        return when (slot.type) {
            SlotType.STRING -> (value as? String)?.isNotBlank() == true
            SlotType.COLOR -> {
                val s = value as? String ?: return false
                ColorTable.isKnown(s)
            }
            SlotType.ENUM, SlotType.PRESET_ID -> {
                val s = value as? String ?: return false
                s in slot.allowedValues
            }
            SlotType.INT -> {
                val n = (value as? Number)?.toInt() ?: return false
                val minOk = slot.minValue == null || n >= slot.minValue
                val maxOk = slot.maxValue == null || n <= slot.maxValue
                minOk && maxOk
            }
            SlotType.INT_BOX_4 -> {
                val box = value as? List<*> ?: return false
                box.size == 4 && box.all { it is Int && (slot.minValue == null || it >= slot.minValue) }
            }
            SlotType.STRING_LIST -> {
                val list = value as? List<*> ?: return false
                val minOk = slot.minValue == null || list.size >= slot.minValue
                val maxOk = slot.maxValue == null || list.size <= slot.maxValue
                minOk && maxOk && list.all { it is String && it.isNotBlank() }
            }
        }
    }

    // Pull options strictly from the slot schema (allowedValues first, then declared missingOptions) — never invent.
    private fun optionsForSlot(slot: SlotDefinition): List<String> =
        if (slot.allowedValues.isNotEmpty()) {
            slot.allowedValues
        } else {
            slot.missingOptions
        }

    private fun parseDefaultValue(slot: SlotDefinition, defaultVal: String): Any = when (slot.type) {
        SlotType.INT -> defaultVal.toIntOrNull() ?: defaultVal
        else -> defaultVal
    }
}
