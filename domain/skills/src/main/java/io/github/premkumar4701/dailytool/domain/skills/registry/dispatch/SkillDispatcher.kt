package io.github.premkumar4701.dailytool.domain.skills.registry.dispatch

import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.parser.DimensionParser
import io.github.premkumar4701.dailytool.domain.skills.registry.request.RequestBuildResult
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillRequestBuilder
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult

class SkillDispatcher private constructor(
    private val executors: Map<String, suspend (SkillExecutionRequest) -> SkillExecutionResult<Any?>>,
    private val dpi: Double
) {
    fun hasExecutor(skillId: String): Boolean = skillId in executors

    suspend fun dispatch(routing: RoutingResult.Dispatch): SkillDispatchOutput {
        val buildResult = SkillRequestBuilder.build(routing, dpi = dpi)
        if (buildResult is RequestBuildResult.Invalid) {
            val message = buildResult.errors.joinToString("; ") { "${it.field}: ${it.message}" }
            return SkillDispatchOutput(
                skillId = routing.skillId,
                result = SkillExecutionResult.PartialFailure(
                    rollbackState = null,
                    reason = "Invalid request for ${displayNameFor(routing.skillId)}: $message",
                    recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS
                )
            )
        }

        val valid = buildResult as RequestBuildResult.Valid
        val invoker = executors[routing.skillId]
            ?: return SkillDispatchOutput(
                skillId = routing.skillId,
                result = SkillExecutionResult.PartialFailure(
                    rollbackState = null,
                    reason = "${displayNameFor(routing.skillId)} is not available yet.",
                    recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS
                ),
                warnings = valid.warnings
            )

        val executionResult = try {
            invoker(valid.request)
        } catch (t: Throwable) {
            SkillExecutionResult.Unrecoverable(
                cause = t,
                userMessage = "${displayNameFor(routing.skillId)} failed: ${t.message ?: "unexpected error"}"
            )
        }
        val payloadMeta = when (executionResult) {
            is SkillExecutionResult.Success -> executionResult.data as? SkillDispatchMetadata
            is SkillExecutionResult.PartialFailure -> executionResult.rollbackState as? SkillDispatchMetadata
            is SkillExecutionResult.Unrecoverable -> null
        }
        val combinedWarnings = if (payloadMeta == null || payloadMeta.warnings.isEmpty()) {
            valid.warnings
        } else {
            (valid.warnings + payloadMeta.warnings).distinct()
        }
        val liftedNotices = payloadMeta?.notices?.distinct().orEmpty()
        return SkillDispatchOutput(
            skillId = routing.skillId,
            result = executionResult,
            warnings = combinedWarnings,
            notices = liftedNotices
        )
    }

    private fun displayNameFor(skillId: String): String =
        SkillRegistry.findById(skillId)?.displayName ?: skillId

    class Builder(private val dpi: Double = DimensionParser.DEFAULT_DPI) {
        private val map = mutableMapOf<String, suspend (SkillExecutionRequest) -> SkillExecutionResult<Any?>>()

        fun bindPassportPhoto(
            executor: SkillExecutor<SkillExecutionRequest.PassportPhoto, *>
        ): Builder = bind(SkillRegistry.ID_PASSPORT_PHOTO) {
            executor.execute(it as SkillExecutionRequest.PassportPhoto)
        }

        fun bindResizeCompress(
            executor: SkillExecutor<SkillExecutionRequest.ResizeCompressPhoto, *>
        ): Builder = bind(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO) {
            executor.execute(it as SkillExecutionRequest.ResizeCompressPhoto)
        }

        fun bindRemoveBackground(
            executor: SkillExecutor<SkillExecutionRequest.RemoveBackground, *>
        ): Builder = bind(SkillRegistry.ID_REMOVE_BACKGROUND) {
            executor.execute(it as SkillExecutionRequest.RemoveBackground)
        }

        fun bindRecolorGarment(
            executor: SkillExecutor<SkillExecutionRequest.RecolorGarment, *>
        ): Builder = bind(SkillRegistry.ID_RECOLOR_GARMENT) {
            executor.execute(it as SkillExecutionRequest.RecolorGarment)
        }

        fun bindInpaintBlemish(
            executor: SkillExecutor<SkillExecutionRequest.InpaintBlemish, *>
        ): Builder = bind(SkillRegistry.ID_INPAINT_BLEMISH) {
            executor.execute(it as SkillExecutionRequest.InpaintBlemish)
        }

        fun bindSummarizeDocument(
            executor: SkillExecutor<SkillExecutionRequest.SummarizeDocument, *>
        ): Builder = bind(SkillRegistry.ID_SUMMARIZE_DOCUMENT) {
            executor.execute(it as SkillExecutionRequest.SummarizeDocument)
        }

        fun bindSearchDocument(
            executor: SkillExecutor<SkillExecutionRequest.SearchDocument, *>
        ): Builder = bind(SkillRegistry.ID_SEARCH_DOCUMENT) {
            executor.execute(it as SkillExecutionRequest.SearchDocument)
        }

        fun bindSmartPatch(
            executor: SkillExecutor<SkillExecutionRequest.SmartPatch, *>
        ): Builder = bind(SkillRegistry.ID_SMART_PATCH) {
            executor.execute(it as SkillExecutionRequest.SmartPatch)
        }

        private fun bind(
            skillId: String,
            invoker: suspend (SkillExecutionRequest) -> SkillExecutionResult<Any?>
        ): Builder {
            map[skillId] = invoker
            return this
        }

        fun build(): SkillDispatcher = SkillDispatcher(map.toMap(), dpi)
    }
}
