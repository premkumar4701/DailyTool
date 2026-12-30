package io.github.premkumar4701.dailytool.domain.skills.registry.dispatch

import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest

fun interface SkillExecutor<in R : SkillExecutionRequest, out T> {
    suspend fun execute(request: R): SkillExecutionResult<T>
}

/**
 * Typed, UI-safe notices lifted out of skill results into [SkillDispatchOutput.notices],
 * kept separate from [SkillDispatchOutput.warnings].
 */
sealed interface SkillNotice {
    data object OcrVerify : SkillNotice
    data class AiGeneratedSummary(val range: String) : SkillNotice
    data object EditedCopy : SkillNotice
    data object LargeArea : SkillNotice
    data object OcrCopyOnly : SkillNotice
}

/**
 * Implemented by skill output or rollback payloads that carry structured warnings
 * and/or typed notices so [SkillDispatcher] lifts them into [SkillDispatchOutput].
 */
interface SkillDispatchMetadata {
    val warnings: List<String>
    val notices: List<SkillNotice>
}

data class SkillDispatchOutput(
    val skillId: String,
    val result: SkillExecutionResult<Any?>,
    val warnings: List<String> = emptyList(),
    val notices: List<SkillNotice> = emptyList()
)
