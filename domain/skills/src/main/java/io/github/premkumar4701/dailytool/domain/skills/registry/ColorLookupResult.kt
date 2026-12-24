package io.github.premkumar4701.dailytool.domain.skills.registry

sealed interface ColorLookupResult {
    data class Found(val hex: String, val matchedKey: String) : ColorLookupResult
    data class Unknown(val rawInput: String) : ColorLookupResult
}
