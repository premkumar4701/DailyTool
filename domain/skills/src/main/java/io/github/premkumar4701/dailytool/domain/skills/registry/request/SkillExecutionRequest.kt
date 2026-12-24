package io.github.premkumar4701.dailytool.domain.skills.registry.request

import io.github.premkumar4701.dailytool.domain.skills.registry.model.AspectRatio
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PageRange
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PassportPresetSpec
import io.github.premkumar4701.dailytool.domain.skills.registry.model.RequestValidationError
import io.github.premkumar4701.dailytool.domain.skills.registry.model.ResolvedBox
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth

sealed interface SkillExecutionRequest {
    data class ResizeCompressPhoto(
        val widthPx: Int?,
        val heightPx: Int?,
        val aspectRatio: AspectRatio?,
        val maxKb: Int?,
        val minKb: Int?,
        val fitMode: FitMode,
        val padColorHex: String,
        val backgroundColorHex: String?
    ) : SkillExecutionRequest

    data class PassportPhoto(
        val preset: PassportPresetSpec,
        val widthPx: Int,
        val heightPx: Int,
        val aspectRatio: AspectRatio,
        val backgroundColorHex: String,
        val maxKb: Int?
    ) : SkillExecutionRequest

    data class RecolorGarment(
        val targetColorHex: String
    ) : SkillExecutionRequest

    data class RemoveBackground(
        val replacementColorHex: String,
        val replacementImageId: String?
    ) : SkillExecutionRequest

    data class InpaintBlemish(
        val boundingBox: ResolvedBox
    ) : SkillExecutionRequest

    data class SummarizeDocument(
        val depth: SummaryDepth,
        val focusSection: String?,
        val pageRange: PageRange? = null
    ) : SkillExecutionRequest

    data class SearchDocument(
        val query: String,
        val mode: SearchMode
    ) : SkillExecutionRequest

    data class SmartPatch(
        val targetParagraph: Int,
        val replacementText: String,
        val page: Int?
    ) : SkillExecutionRequest
}

sealed interface RequestBuildResult {
    data class Valid(
        val request: SkillExecutionRequest,
        val warnings: List<String> = emptyList()
    ) : RequestBuildResult
    data class Invalid(
        val skillId: String,
        val errors: List<RequestValidationError>
    ) : RequestBuildResult
}
