package io.github.premkumar4701.dailytool.domain.skills.registry.model

data class UnsupportedCapability(
    val id: String,
    val label: String,
    val triggersEn: List<String>,
    val triggersHinglish: List<String>,
    val userMessage: String,
    val supportedAlternatives: List<String>,
    val sourceNote: String
)
