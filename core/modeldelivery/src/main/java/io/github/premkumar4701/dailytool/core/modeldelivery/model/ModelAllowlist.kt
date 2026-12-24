package io.github.premkumar4701.dailytool.core.modeldelivery.model

import android.content.Context
import io.github.premkumar4701.dailytool.core.modeldelivery.internal.SimpleJson

/**
 * Runtime configuration required when loading an allowlisted model into LlmEngine.
 */
data class ModelRequiredConfig(
    val nCtx: Int,
    val nBatch: Int,
    val useExtraBufts: Boolean
)

/**
 * Single allowlisted v1.0 model entry parsed from `model_allowlist.json`.
 */
data class AllowlistedModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val tier: String,
    val requiredConfig: ModelRequiredConfig
) {
    /**
     * Returns true only when [sha256] is a valid 64-character lowercase/uppercase hex digest.
     * Placeholder entries fail closed so unverified files are never accepted.
     */
    val hasValidSha256: Boolean
        get() = SHA256_HEX_REGEX.matches(sha256)

    companion object {
        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    }
}

/**
 * Allowlist manifest of supported v1.0 GGUF models.
 */
data class ModelAllowlist(
    val schemaVersion: Int,
    val defaultModelId: String,
    val models: List<AllowlistedModel>
) {
    fun findById(id: String): AllowlistedModel? =
        models.firstOrNull { it.id == id }

    fun findByFileName(fileName: String): AllowlistedModel? =
        models.firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }

    fun findBySize(sizeBytes: Long): AllowlistedModel? =
        models.firstOrNull { it.sizeBytes == sizeBytes }

    /**
     * Matches only entries that have a real 64-hex SHA-256 digest (fail-closed).
     */
    fun matchBySha256(sha256: String): AllowlistedModel? {
        val normalized = sha256.trim().lowercase()
        if (normalized.length != 64) return null
        return models.firstOrNull { it.hasValidSha256 && it.sha256.lowercase() == normalized }
    }

    /**
     * Returns the allowlisted candidate that best explains a hash mismatch when a file looks like
     * a known model (explicit expected ID, matching filename, or exact byte size).
     */
    fun findMismatchCandidate(
        expectedModelId: String? = null,
        fileName: String? = null,
        sizeBytes: Long? = null
    ): AllowlistedModel? {
        if (!expectedModelId.isNullOrBlank()) {
            findById(expectedModelId)?.takeIf { it.hasValidSha256 }?.let { return it }
        }
        if (!fileName.isNullOrBlank()) {
            findByFileName(fileName)?.takeIf { it.hasValidSha256 }?.let { return it }
        }
        if (sizeBytes != null && sizeBytes > 0L) {
            findBySize(sizeBytes)?.takeIf { it.hasValidSha256 }?.let { return it }
        }
        return null
    }

    companion object {
        const val ASSET_FILE_NAME = "model_allowlist.json"

        fun loadFromAssets(
            context: Context,
            assetFileName: String = ASSET_FILE_NAME
        ): ModelAllowlist {
            val json = context.assets.open(assetFileName).bufferedReader().use { it.readText() }
            return parse(json)
        }

        fun parse(json: String): ModelAllowlist {
            val root = SimpleJson.parseObject(json)
            val schemaVersion = (root["schemaVersion"] as? Long)?.toInt()
                ?: throw IllegalArgumentException("Missing integer 'schemaVersion'")
            val defaultModelId = root["defaultModelId"] as? String
                ?: throw IllegalArgumentException("Missing string 'defaultModelId'")
            @Suppress("UNCHECKED_CAST")
            val rawModels = root["models"] as? List<Any?>
                ?: throw IllegalArgumentException("Missing array 'models'")
            if (rawModels.isEmpty()) {
                throw IllegalArgumentException("Allowlist 'models' array must not be empty")
            }

            val models = rawModels.map { item ->
                @Suppress("UNCHECKED_CAST")
                val obj = item as? Map<String, Any?>
                    ?: throw IllegalArgumentException("Each model entry must be a JSON object")
                @Suppress("UNCHECKED_CAST")
                val cfg = obj["requiredConfig"] as? Map<String, Any?>
                    ?: throw IllegalArgumentException("Missing 'requiredConfig' for model '${obj["id"]}'")

                AllowlistedModel(
                    id = obj["id"] as? String
                        ?: throw IllegalArgumentException("Missing 'id'"),
                    displayName = obj["displayName"] as? String
                        ?: throw IllegalArgumentException("Missing 'displayName'"),
                    fileName = obj["fileName"] as? String
                        ?: throw IllegalArgumentException("Missing 'fileName'"),
                    sizeBytes = obj["sizeBytes"] as? Long
                        ?: throw IllegalArgumentException("Missing 'sizeBytes'"),
                    sha256 = obj["sha256"] as? String
                        ?: throw IllegalArgumentException("Missing 'sha256'"),
                    tier = obj["tier"] as? String ?: "default",
                    requiredConfig = ModelRequiredConfig(
                        nCtx = (cfg["nCtx"] as? Long)?.toInt()
                            ?: throw IllegalArgumentException("Missing 'requiredConfig.nCtx'"),
                        nBatch = (cfg["nBatch"] as? Long)?.toInt()
                            ?: throw IllegalArgumentException("Missing 'requiredConfig.nBatch'"),
                        useExtraBufts = cfg["useExtraBufts"] as? Boolean
                            ?: throw IllegalArgumentException("Missing 'requiredConfig.useExtraBufts'")
                    )
                )
            }

            return ModelAllowlist(
                schemaVersion = schemaVersion,
                defaultModelId = defaultModelId,
                models = models
            )
        }
    }
}
