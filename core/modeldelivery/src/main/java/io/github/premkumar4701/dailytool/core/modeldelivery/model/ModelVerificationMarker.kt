package io.github.premkumar4701.dailytool.core.modeldelivery.model

import io.github.premkumar4701.dailytool.core.modeldelivery.internal.SimpleJson
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persisted after full SHA-256 verification on import (or first PAD completion) so subsequent
 * app launches only verify file existence, size, and last-modified time.
 */
data class ModelVerificationMarker(
    val modelId: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val sha256: String,
    val verifiedAtMs: Long
) {
    fun matchesFileMetadata(file: File): Boolean =
        file.exists() &&
            file.isFile &&
            file.canRead() &&
            file.length() == sizeBytes &&
            file.lastModified() == lastModifiedMs

    fun toJson(): String = buildString {
        append('{')
        append("\"modelId\":").append(SimpleJson.quote(modelId)).append(',')
        append("\"fileName\":").append(SimpleJson.quote(fileName)).append(',')
        append("\"filePath\":").append(SimpleJson.quote(filePath)).append(',')
        append("\"sizeBytes\":").append(sizeBytes).append(',')
        append("\"lastModifiedMs\":").append(lastModifiedMs).append(',')
        append("\"sha256\":").append(SimpleJson.quote(sha256.lowercase())).append(',')
        append("\"verifiedAtMs\":").append(verifiedAtMs)
        append('}')
    }

    companion object {
        fun fromJson(json: String): ModelVerificationMarker {
            val obj = SimpleJson.parseObject(json)
            return ModelVerificationMarker(
                modelId = obj["modelId"] as? String
                    ?: throw IllegalArgumentException("Missing 'modelId'"),
                fileName = obj["fileName"] as? String
                    ?: throw IllegalArgumentException("Missing 'fileName'"),
                filePath = obj["filePath"] as? String
                    ?: throw IllegalArgumentException("Missing 'filePath'"),
                sizeBytes = obj["sizeBytes"] as? Long
                    ?: throw IllegalArgumentException("Missing 'sizeBytes'"),
                lastModifiedMs = obj["lastModifiedMs"] as? Long
                    ?: throw IllegalArgumentException("Missing 'lastModifiedMs'"),
                sha256 = obj["sha256"] as? String
                    ?: throw IllegalArgumentException("Missing 'sha256'"),
                verifiedAtMs = obj["verifiedAtMs"] as? Long
                    ?: throw IllegalArgumentException("Missing 'verifiedAtMs'")
            )
        }
    }
}

/**
 * Stores and validates [ModelVerificationMarker] files atomically inside `modelsDir`.
 */
class ModelVerificationMarkerStore(
    private val modelsDir: File,
    private val markerFileName: String = DEFAULT_MARKER_FILE_NAME
) {
    private val markerFile: File
        get() = File(modelsDir, markerFileName)

    fun load(): ModelVerificationMarker? {
        val file = markerFile
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            ModelVerificationMarker.fromJson(file.readText())
        }.getOrNull()
    }

    fun save(marker: ModelVerificationMarker) {
        if (!modelsDir.exists()) {
            modelsDir.mkdirs()
        }
        val tmp = File(modelsDir, "$markerFileName.tmp")
        try {
            tmp.writeText(marker.toJson())
            try {
                Files.move(
                    tmp.toPath(),
                    markerFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    markerFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            if (tmp.exists()) {
                tmp.delete()
            }
        }
    }

    fun clear() {
        val file = markerFile
        if (file.exists()) {
            file.delete()
        }
    }

    /**
     * Performs the cheap startup verification: checks marker exists, still matches an allowlisted
     * model's SHA-256, and matches the file's current size and mtime. Never re-hashes on launch.
     */
    fun checkCheapStartup(allowlist: ModelAllowlist): ModelVerificationMarker? {
        val marker = load() ?: return null
        val allowed = allowlist.findById(marker.modelId) ?: run {
            clear()
            return null
        }
        if (!allowed.hasValidSha256 || !allowed.sha256.equals(marker.sha256, ignoreCase = true)) {
            clear()
            return null
        }
        val target = File(marker.filePath)
        if (!marker.matchesFileMetadata(target)) {
            clear()
            return null
        }
        return marker
    }

    companion object {
        const val DEFAULT_MARKER_FILE_NAME = ".verified_model.json"
    }
}
