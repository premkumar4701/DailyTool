package io.github.premkumar4701.dailytool.telemetry

import io.github.premkumar4701.dailytool.telemetry.model.ProcStatusMemory

/**
 * Pure parser for `/proc/self/status` memory fields.
 */
object ProcStatusParser {

    fun parse(content: String): ProcStatusMemory {
        if (content.isBlank()) return ProcStatusMemory()
        val valuesKb = mutableMapOf<String, Long>()
        content.lineSequence().forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) return@forEach
            val key = line.substring(0, colonIdx).trim()
            val valueToken = line.substring(colonIdx + 1).trim().split(Regex("\\s+")).firstOrNull()
            val kb = valueToken?.toLongOrNull() ?: return@forEach
            valuesKb[key] = kb
        }
        return ProcStatusMemory(
            vmRssKb = valuesKb["VmRSS"] ?: 0L,
            vmHwmKb = valuesKb["VmHWM"] ?: 0L,
            rssAnonKb = valuesKb["RssAnon"] ?: 0L,
            rssFileKb = valuesKb["RssFile"] ?: 0L,
            rssShmemKb = valuesKb["RssShmem"] ?: 0L
        )
    }
}
