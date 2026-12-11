package io.github.premkumar4701.dailytool.telemetry.model

/**
 * Resident memory breakdown parsed from Linux `/proc/self/status`.
 */
data class ProcStatusMemory(
    val vmRssKb: Long = 0L,
    val vmHwmKb: Long = 0L,
    val rssAnonKb: Long = 0L,
    val rssFileKb: Long = 0L,
    val rssShmemKb: Long = 0L
)
