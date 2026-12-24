package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SuggestedAction

object SuggestedActions {

    val IMAGE_ACTIONS: List<SuggestedAction> = listOf(
        SuggestedAction(SkillRegistry.ID_PASSPORT_PHOTO, "Passport / Visa Photo"),
        SuggestedAction(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, "Resize / Compress"),
        SuggestedAction(SkillRegistry.ID_REMOVE_BACKGROUND, "Change Background"),
        SuggestedAction(SkillRegistry.ID_RECOLOR_GARMENT, "Change Clothes Color"),
        SuggestedAction(SkillRegistry.ID_INPAINT_BLEMISH, "Remove Blemish")
    )

    val DOCUMENT_ACTIONS: List<SuggestedAction> = listOf(
        SuggestedAction(SkillRegistry.ID_SUMMARIZE_DOCUMENT, "Summarize"),
        SuggestedAction(SkillRegistry.ID_SEARCH_DOCUMENT, "Search"),
        SuggestedAction(SkillRegistry.ID_SMART_PATCH, "Replace Paragraph")
    )

    fun forFileType(fileType: FileKind): List<SuggestedAction> = when (fileType) {
        FileKind.IMAGE -> IMAGE_ACTIONS
        FileKind.DOCUMENT -> DOCUMENT_ACTIONS
        FileKind.UNKNOWN -> IMAGE_ACTIONS + DOCUMENT_ACTIONS
    }

    fun startSkill(
        skillId: String,
        rawPrompt: String = "",
        fileType: FileKind = FileKind.UNKNOWN
    ): RoutingResult {
        val skill = SkillRegistry.findById(skillId)
            ?: return RoutingResult.NoConfidentMatch("Unknown skill '$skillId'")
        if (fileType != FileKind.UNKNOWN &&
            skill.supportedFileKinds.isNotEmpty() &&
            fileType !in skill.supportedFileKinds
        ) {
            val actions = forFileType(fileType)
            val expectedLabel = skill.supportedFileKinds.joinToString("/") { it.name.lowercase() }
            val actualLabel = fileType.name.lowercase()
            return RoutingResult.NeedClarification(
                question = "${skill.displayName} works on $expectedLabel files, not $actualLabel files. Choose an action for this $actualLabel:",
                options = actions.map { it.label },
                suggestedActions = actions
            )
        }
        val extracted = if (rawPrompt.isBlank()) {
            emptyMap()
        } else {
            SlotExtractor.extract(skill, rawPrompt)
        }
        return SlotCompletenessGate.evaluate(
            skill = skill,
            extractedSlots = extracted,
            matchedKeyword = "chip:$skillId"
        )
    }
}
