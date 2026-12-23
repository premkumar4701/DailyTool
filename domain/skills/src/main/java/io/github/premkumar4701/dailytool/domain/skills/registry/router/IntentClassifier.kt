package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.model.IntentPrediction

interface IntentClassifier {
    fun classify(normalizedText: String): IntentPrediction
}
