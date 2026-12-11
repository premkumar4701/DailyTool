package io.github.premkumar4701.dailytool.telemetry.model

import java.util.Locale

/**
 * Snapshot of current app and system memory consumption for Spike 1 & Spike 2 diagnostics.
 */
data class MemoryTelemetrySnapshot(
    val totalPssKb: Int,
    val nativePssKb: Int,
    val dalvikPssKb: Int,
    val otherPssKb: Int,
    val totalPrivateDirtyKb: Int,
    val totalSharedCleanKb: Int,
    val nativeHeapAllocatedKb: Long,
    val dalvikUsedKb: Long,
    val dalvikMaxKb: Long,
    val procStatus: ProcStatusMemory,
    val deviceAvailMb: Long,
    val deviceTotalMb: Long,
    val isLowMemory: Boolean
) {
    fun formatSummary(): String {
        return buildString {
            appendLine(
                String.format(
                    Locale.US,
                    "Total PSS: %.1f MB (Native: %.1f, Dalvik: %.1f, Other: %.1f)",
                    totalPssKb / 1024.0,
                    nativePssKb / 1024.0,
                    dalvikPssKb / 1024.0,
                    otherPssKb / 1024.0
                )
            )
            appendLine(
                String.format(
                    Locale.US,
                    "PrivateDirty: %.1f MB | SharedClean (mmap): %.1f MB",
                    totalPrivateDirtyKb / 1024.0,
                    totalSharedCleanKb / 1024.0
                )
            )
            appendLine(
                String.format(
                    Locale.US,
                    "Native Heap: %.1f MB | Dalvik Heap: %.1f / %.1f MB",
                    nativeHeapAllocatedKb / 1024.0,
                    dalvikUsedKb / 1024.0,
                    dalvikMaxKb / 1024.0
                )
            )
            if (procStatus.vmRssKb > 0) {
                appendLine(
                    String.format(
                        Locale.US,
                        "Proc VmRSS: %.1f MB (HWM: %.1f, Anon: %.1f, File: %.1f)",
                        procStatus.vmRssKb / 1024.0,
                        procStatus.vmHwmKb / 1024.0,
                        procStatus.rssAnonKb / 1024.0,
                        procStatus.rssFileKb / 1024.0
                    )
                )
            }
            append(
                String.format(
                    Locale.US,
                    "Device RAM: %d / %d MB avail%s",
                    deviceAvailMb,
                    deviceTotalMb,
                    if (isLowMemory) " [LOW MEMORY]" else ""
                )
            )
        }
    }
}
