package io.github.premkumar4701.dailytool.engine.llm.model

/**
 * Result of verifying direct zero-copy POSIX mmap() access on a model or probe file.
 */
data class MmapProbeResult(
    val success: Boolean,
    val filePath: String,
    val sizeBytes: Long,
    val mapDurationMicros: Long,
    val magicHeader: String,
    val rawReport: String
) {
    companion object {
        fun parse(filePath: String, raw: String): MmapProbeResult {
            if (!raw.startsWith("OK|")) {
                return MmapProbeResult(
                    success = false,
                    filePath = filePath,
                    sizeBytes = 0L,
                    mapDurationMicros = 0L,
                    magicHeader = "",
                    rawReport = raw
                )
            }
            val fields = raw.removePrefix("OK|")
                .split("|")
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
                }
                .toMap()

            return MmapProbeResult(
                success = true,
                filePath = fields["path"] ?: filePath,
                sizeBytes = fields["sizeBytes"]?.toLongOrNull() ?: 0L,
                mapDurationMicros = fields["mapUs"]?.toLongOrNull() ?: 0L,
                magicHeader = fields["magic"].orEmpty(),
                rawReport = raw
            )
        }
    }
}
