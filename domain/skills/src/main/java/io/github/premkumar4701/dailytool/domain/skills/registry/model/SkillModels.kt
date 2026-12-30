package io.github.premkumar4701.dailytool.domain.skills.registry.model

enum class SkillCategory {
    ACTION,
    META
}

// Explicit IDs instead of ::class.simpleName because R8 obfuscates class names in release builds.
enum class SkillExecutorRef(val executorId: String) {
    IMAGE_TRANSFORM("image_transform_skill"),
    GARMENT_RECOLOR("garment_recolor_skill"),
    REMOVE_BACKGROUND("remove_background_skill"),
    INPAINT_BLEMISH("inpaint_blemish_skill"),
    DOCUMENT_SUMMARY("document_summary_skill"),
    DOCUMENT_SEARCH("document_search_skill"),
    SMART_PATCH("smart_patch_skill"),
    NONE("none")
}

enum class SlotType {
    STRING,
    COLOR,
    ENUM,
    INT,
    INT_BOX_4,
    STRING_LIST,
    PRESET_ID
}

data class SlotDefinition(
    val name: String,
    val type: SlotType,
    val required: Boolean,
    val defaultValue: String? = null,
    val allowedValues: List<String> = emptyList(),
    val minValue: Int? = null,
    val maxValue: Int? = null,
    val description: String,
    val missingQuestion: String? = null,
    val missingOptions: List<String> = emptyList(),
    val llmVisible: Boolean = true,
    val derivedNote: String? = null
)

data class SkillDefinition(
    val id: String,
    val displayName: String,
    val description: String,
    val category: SkillCategory,
    val executor: SkillExecutorRef,
    val keywordsEn: List<String>,
    val keywordsHinglish: List<String>,
    val keywordsTanglish: List<String> = emptyList(),
    val weakKeywords: List<String> = emptyList(),
    val supportedFileKinds: Set<FileKind> = emptySet(),
    val slots: List<SlotDefinition>,
    val anyOfRequiredSlotGroups: List<List<String>> = emptyList(),
    val wrapsSkillId: String? = null,
    val unsupportedNotes: List<String> = emptyList(),
    val derivedFieldsNote: String? = null,
    val promptExample: PromptExample? = null
) {
    val allKeywords: List<String>
        get() = (keywordsEn + keywordsHinglish + keywordsTanglish).distinctBy { it.trim().lowercase() }

    val requiredSlots: List<SlotDefinition>
        get() = slots.filter { it.required }

    val optionalSlots: List<SlotDefinition>
        get() = slots.filterNot { it.required }
}

data class IntentAlternative(
    val skillId: String,
    val confidence: Float
) {
    init {
        require(confidence in 0f..1f) { "Confidence must be in 0..1, got $confidence" }
    }
}

data class IntentPrediction(
    val skillId: String,
    val confidence: Float,
    val alternatives: List<IntentAlternative> = emptyList()
) {
    init {
        require(confidence in 0f..1f) { "Confidence must be in 0..1, got $confidence" }
        require(alternatives.size <= 2) { "Expected at most top-2 alternatives, got ${alternatives.size}" }
    }
}
