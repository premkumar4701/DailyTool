package io.github.premkumar4701.dailytool.domain.skills.registry

import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillCategory
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillExecutorRef
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotType
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillRegistryTest {

    @Test
    fun `all ten skills and meta tools are registered with unique explicit ids`() {
        val skills = SkillRegistry.ALL_SKILLS
        assertEquals(10, skills.size)
        assertEquals(8, SkillRegistry.ACTION_SKILLS.size)
        assertEquals(2, SkillRegistry.META_TOOLS.size)

        val ids = skills.map { it.id }
        assertEquals("Skill IDs must be unique", ids.size, ids.toSet().size)

        val expectedIds = setOf(
            "skill_resize_compress_photo",
            "skill_create_passport_photo",
            "skill_recolor_garment",
            "skill_remove_background",
            "skill_inpaint_blemish",
            "skill_summarize_document",
            "skill_search_document",
            "skill_create_smart_patch",
            "tool_ask_clarification",
            "tool_unsupported"
        )
        assertEquals(expectedIds, ids.toSet())
    }

    @Test
    fun `passport photo wraps resize compress photo over shared IMAGE_TRANSFORM executor`() {
        assertEquals(SkillExecutorRef.IMAGE_TRANSFORM, SkillRegistry.RESIZE_COMPRESS_PHOTO.executor)
        assertEquals(SkillExecutorRef.IMAGE_TRANSFORM, SkillRegistry.PASSPORT_PHOTO.executor)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, SkillRegistry.PASSPORT_PHOTO.wrapsSkillId)

        assertEquals(SkillExecutorRef.NONE, SkillRegistry.ASK_CLARIFICATION.executor)
        assertEquals(SkillExecutorRef.NONE, SkillRegistry.UNSUPPORTED.executor)

        val actionWithoutTransform = SkillRegistry.ACTION_SKILLS
            .filterNot { it.id == SkillRegistry.ID_RESIZE_COMPRESS_PHOTO || it.id == SkillRegistry.ID_PASSPORT_PHOTO }
        val nonTransformExecutors = actionWithoutTransform.map { it.executor }
        assertTrue(nonTransformExecutors.none { it == SkillExecutorRef.NONE || it == SkillExecutorRef.IMAGE_TRANSFORM })
        assertEquals(nonTransformExecutors.size, nonTransformExecutors.toSet().size)

        val allExecutorIds = SkillExecutorRef.entries.map { it.executorId }
        assertEquals(allExecutorIds.size, allExecutorIds.toSet().size)
        assertTrue(allExecutorIds.all { it.isNotBlank() })
    }

    @Test
    fun `resize compress photo schema matches spec`() {
        val skill = SkillRegistry.RESIZE_COMPRESS_PHOTO
        val slotNames = skill.slots.map { it.name }.toSet()
        assertEquals(
            setOf("width", "height", "aspect_ratio", "max_kb", "min_kb", "fit_mode", "pad_color", "background_color"),
            slotNames
        )

        val fitMode = skill.slots.first { it.name == "fit_mode" }
        assertEquals(FitMode.CROP_TO_FILL.wireName, fitMode.defaultValue)
        assertEquals(listOf("crop_to_fill", "pad", "stretch"), fitMode.allowedValues)

        assertEquals(
            listOf(listOf("width", "height", "aspect_ratio", "max_kb")),
            skill.anyOfRequiredSlotGroups
        )
    }

    @Test
    fun `every skill has unique slot names and valid slot defaults`() {
        for (skill in SkillRegistry.ALL_SKILLS) {
            val slotNames = skill.slots.map { it.name }
            assertEquals("Duplicate slot name in ${skill.id}", slotNames.size, slotNames.toSet().size)

            for (slot in skill.slots) {
                assertTrue("Blank slot description in ${skill.id}.${slot.name}", slot.description.isNotBlank())

                if (slot.required) {
                    assertNull(
                        "Required slot ${skill.id}.${slot.name} should not define a defaultValue",
                        slot.defaultValue
                    )
                    if (skill.category == SkillCategory.ACTION) {
                        assertFalse(
                            "Required action slot ${skill.id}.${slot.name} must define missingQuestion",
                            slot.missingQuestion.isNullOrBlank()
                        )
                    }
                }

                val default = slot.defaultValue
                if (default != null) {
                    when (slot.type) {
                        SlotType.ENUM, SlotType.PRESET_ID -> {
                            assertTrue(
                                "Default '$default' for ${skill.id}.${slot.name} must be in allowedValues ${slot.allowedValues}",
                                default in slot.allowedValues
                            )
                        }
                        SlotType.COLOR -> {
                            assertTrue(
                                "Color default '$default' for ${skill.id}.${slot.name} must resolve in ColorTable",
                                ColorTable.isKnown(default)
                            )
                        }
                        SlotType.INT -> {
                            val intDefault = default.toIntOrNull()
                            assertNotNull("INT default '$default' must parse as Int", intDefault)
                            slot.minValue?.let { min ->
                                assertTrue("Default $intDefault < min $min", intDefault!! >= min)
                            }
                            slot.maxValue?.let { max ->
                                assertTrue("Default $intDefault > max $max", intDefault!! <= max)
                            }
                        }
                        SlotType.STRING, SlotType.INT_BOX_4, SlotType.STRING_LIST -> Unit
                    }
                }

                if (slot.type == SlotType.ENUM || slot.type == SlotType.PRESET_ID) {
                    assertTrue(
                        "${skill.id}.${slot.name} must declare non-empty allowedValues",
                        slot.allowedValues.isNotEmpty()
                    )
                }
            }
        }
    }

    @Test
    fun `spike 5c schema fixes and llm visibility rules are enforced`() {
        val passportVisibleSlots = SkillRegistry.PASSPORT_PHOTO.slots
            .filter { it.llmVisible }
            .map { it.name }
            .toSet()
        assertFalse("width" in passportVisibleSlots)
        assertFalse("height" in passportVisibleSlots)
        assertFalse("target_width_px" in passportVisibleSlots)
        assertFalse("target_height_px" in passportVisibleSlots)
        assertFalse("aspect_ratio" in passportVisibleSlots)
        assertTrue("preset_id" in passportVisibleSlots)
        assertTrue("max_kb" in passportVisibleSlots)

        val passportAllSlotNames = SkillRegistry.PASSPORT_PHOTO.slots.map { it.name }.toSet()
        assertTrue("width" in passportAllSlotNames)
        assertTrue("height" in passportAllSlotNames)

        val pageSlot = SkillRegistry.SMART_PATCH.slots.find { it.name == "page" }
        assertNotNull(pageSlot)
        assertFalse(pageSlot!!.required)
        assertEquals(SlotType.INT, pageSlot.type)
        assertEquals(1, pageSlot.minValue)
        assertNull(pageSlot.defaultValue)

        val depthSlot = SkillRegistry.SUMMARIZE_DOCUMENT.slots.first { it.name == "depth" }
        assertFalse(depthSlot.required)
        assertEquals("brief", depthSlot.defaultValue)
        assertEquals(listOf("brief", "detailed"), depthSlot.allowedValues)
        val focusSlot = SkillRegistry.SUMMARIZE_DOCUMENT.slots.first { it.name == "focus_section" }
        assertFalse(focusSlot.required)
        assertNull(focusSlot.defaultValue)

        val searchTypeSlot = SkillRegistry.SEARCH_DOCUMENT.slots.first { it.name == "search_type" }
        assertFalse(searchTypeSlot.required)
        assertEquals("exact", searchTypeSlot.defaultValue)
        assertEquals(listOf("exact", "regex"), searchTypeSlot.allowedValues)
        assertFalse("amount_range" in searchTypeSlot.allowedValues)

        val optionsSlot = SkillRegistry.ASK_CLARIFICATION.slots.first { it.name == "options" }
        assertTrue(optionsSlot.required)
        assertEquals(2, optionsSlot.minValue)
    }

    @Test
    fun `standalone generic words are removed and routing rule is longest_match`() {
        assertEquals("longest_match", SkillRegistry.ROUTING_MATCH_RULE)

        val bannedStandalone = setOf("hatao", "patch", "color", "colour", "background", "bg")
        for (skill in SkillRegistry.ACTION_SKILLS) {
            val normalized = skill.allKeywords.map { it.trim().lowercase() }.toSet()
            for (word in bannedStandalone) {
                assertFalse(
                    "Banned standalone generic keyword '$word' found in ${skill.id}",
                    word in normalized
                )
            }
        }
    }

    @Test
    fun `lookup by id returns exact skill or null`() {
        assertEquals(SkillRegistry.RESIZE_COMPRESS_PHOTO, SkillRegistry.findById("skill_resize_compress_photo"))
        assertEquals(SkillRegistry.PASSPORT_PHOTO, SkillRegistry.findById("skill_create_passport_photo"))
        assertEquals(SkillRegistry.UNSUPPORTED, SkillRegistry.findById("tool_unsupported"))
        assertNull(SkillRegistry.findById("does_not_exist"))
    }

    @Test
    fun `report keyword collisions and cross-skill substring overlaps without auto-resolving`() {
        val exactCollisions = SkillRegistry.findKeywordCollisions()
        println("=== Exact Keyword Collisions Across Skills (${exactCollisions.size}) ===")
        if (exactCollisions.isEmpty()) {
            println("  (none)")
        } else {
            exactCollisions.forEach { (keyword, skillIds) ->
                println("  \"$keyword\" -> ${skillIds.joinToString(", ")}")
            }
        }

        val tokenOverlaps = linkedMapOf<String, MutableList<Pair<String, String>>>()
        val actionSkills = SkillRegistry.ACTION_SKILLS
        for (i in actionSkills.indices) {
            for (j in i + 1 until actionSkills.size) {
                val a = actionSkills[i]
                val b = actionSkills[j]
                for (ka in a.allKeywords) {
                    val na = ka.trim().lowercase()
                    for (kb in b.allKeywords) {
                        val nb = kb.trim().lowercase()
                        if (na == nb) continue
                        if (na.contains(nb) || nb.contains(na)) {
                            val pairKey = listOf(na, nb).sorted().joinToString(" <-> ")
                            tokenOverlaps.getOrPut(pairKey) { mutableListOf() }
                                .add(a.id to b.id)
                        }
                    }
                }
            }
        }

        println("=== Substring Overlaps Across Skills (${tokenOverlaps.size}) ===")
        if (tokenOverlaps.isEmpty()) {
            println("  (none)")
        } else {
            tokenOverlaps.forEach { (pair, skills) ->
                val labels = skills.map { "${it.first} | ${it.second}" }.distinct().joinToString("; ")
                println("  $pair -> $labels")
            }
        }

        assertTrue(SkillRegistry.ACTION_SKILLS.all { it.allKeywords.isNotEmpty() })
    }
}
