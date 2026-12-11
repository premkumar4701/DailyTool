package io.github.premkumar4701.dailytool.core.modeldelivery

import com.google.android.play.core.assetpacks.model.AssetPackStorageMethod
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadPackInspection
import java.io.File

/**
 * Inspects an unpacked Play Asset Delivery directory to validate POSIX STORAGE_FILES access.
 */
object PadPackInspector {
    const val PROBE_FILE_NAME = "pad_mmap_probe.bin"

    fun inspectAssetsDir(assetsPath: String?, storageMethod: Int): PadPackInspection {
        if (storageMethod != AssetPackStorageMethod.STORAGE_FILES) {
            return PadPackInspection(
                isMmapReady = false,
                assetsPath = assetsPath,
                storageMethod = storageMethod,
                ggufFiles = emptyList(),
                probeFile = null,
                diagnosticMessage = "Pack storage method ($storageMethod) is not STORAGE_FILES; direct POSIX mmap requires unpacked files."
            )
        }
        if (assetsPath.isNullOrBlank()) {
            return PadPackInspection(
                isMmapReady = false,
                assetsPath = assetsPath,
                storageMethod = storageMethod,
                ggufFiles = emptyList(),
                probeFile = null,
                diagnosticMessage = "AssetPackLocation.assetsPath() returned null."
            )
        }
        val dir = File(assetsPath)
        if (!dir.exists() || !dir.isDirectory) {
            return PadPackInspection(
                isMmapReady = false,
                assetsPath = assetsPath,
                storageMethod = storageMethod,
                ggufFiles = emptyList(),
                probeFile = null,
                diagnosticMessage = "Unpacked assets directory does not exist: $assetsPath"
            )
        }

        val allFiles = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val ggufFiles = allFiles
            .filter { it.extension.equals("gguf", ignoreCase = true) }
            .sortedByDescending { it.length() }
        val probeFile = allFiles.firstOrNull { it.name == PROBE_FILE_NAME }

        val targetSummary = buildList {
            if (ggufFiles.isNotEmpty()) add("${ggufFiles.size} .gguf file(s)")
            if (probeFile != null) add(PROBE_FILE_NAME)
        }.joinToString(", ").ifEmpty { "no verification files found" }

        return PadPackInspection(
            isMmapReady = ggufFiles.isNotEmpty() || probeFile != null,
            assetsPath = assetsPath,
            storageMethod = storageMethod,
            ggufFiles = ggufFiles,
            probeFile = probeFile,
            diagnosticMessage = "STORAGE_FILES POSIX path ready ($targetSummary) at $assetsPath"
        )
    }
}
