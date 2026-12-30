package io.github.premkumar4701.dailytool.feature.studio

/**
 * Distinguishes whether the discard-unsaved-edits confirmation dialog is clearing
 * the entire chat (`NEW_CHAT`) or only closing the active file session (`REMOVE_FILE`).
 */
enum class DiscardConfirmationMode {
    NEW_CHAT,
    REMOVE_FILE,
}
