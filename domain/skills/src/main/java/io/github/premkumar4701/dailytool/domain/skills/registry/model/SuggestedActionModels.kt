package io.github.premkumar4701.dailytool.domain.skills.registry.model

enum class FileKind {
    IMAGE,
    DOCUMENT,
    UNKNOWN
}

data class SuggestedAction(
    val skillId: String,
    val label: String
)
