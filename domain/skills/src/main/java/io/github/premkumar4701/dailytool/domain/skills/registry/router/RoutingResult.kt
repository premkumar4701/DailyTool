package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.model.IntentPrediction
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SuggestedAction
import io.github.premkumar4701.dailytool.domain.skills.registry.model.UnsupportedCapability

sealed interface RoutingResult {
    data class Dispatch(
        val skillId: String,
        val slots: Map<String, Any?>,
        val matchedKeyword: String
    ) : RoutingResult

    data class NeedClarification(
        val question: String,
        val options: List<String>,
        val skillId: String? = null,
        val missingSlots: List<String> = emptyList(),
        val partialSlots: Map<String, Any?> = emptyMap(),
        val suggestedActions: List<SuggestedAction> = emptyList(),
        val isNoMatchFallback: Boolean = false
    ) : RoutingResult

    data class Unsupported(
        val capability: UnsupportedCapability,
        val alternatives: List<String>
    ) : RoutingResult

    data class NoConfidentMatch(
        val reason: String,
        val fallbackPrediction: IntentPrediction? = null
    ) : RoutingResult
}
