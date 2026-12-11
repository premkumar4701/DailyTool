package io.github.premkumar4701.dailytool.core.modeldelivery.model

import java.io.File

/**
 * Pure inspection result for an unpacked Play Asset Delivery pack directory.
 */
data class PadPackInspection(
    val isMmapReady: Boolean,
    val assetsPath: String?,
    val storageMethod: Int,
    val ggufFiles: List<File>,
    val probeFile: File?,
    val diagnosticMessage: String
) {
    val preferredMmapTarget: File?
        get() = ggufFiles.firstOrNull() ?: probeFile
}
