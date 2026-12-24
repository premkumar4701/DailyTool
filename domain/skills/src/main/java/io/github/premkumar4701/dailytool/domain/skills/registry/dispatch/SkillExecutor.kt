package io.github.premkumar4701.dailytool.domain.skills.registry.dispatch

import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest

fun interface SkillExecutor<in R : SkillExecutionRequest, out T> {
    suspend fun execute(request: R): SkillExecutionResult<T>
}

data class SkillDispatchOutput(
    val skillId: String,
    val result: SkillExecutionResult<Any?>,
    val warnings: List<String> = emptyList()
)
