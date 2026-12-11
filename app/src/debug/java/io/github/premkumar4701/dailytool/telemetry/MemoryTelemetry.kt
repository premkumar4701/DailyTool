package io.github.premkumar4701.dailytool.telemetry

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import io.github.premkumar4701.dailytool.telemetry.model.MemoryTelemetrySnapshot
import java.io.File

/**
 * Captures Android Debug/ActivityManager memory metrics alongside `/proc/self/status` RSS breakdown.
 */
object MemoryTelemetry : MemoryTelemetryCollector {

    override fun capture(context: Context): MemoryTelemetrySnapshot {
        val debugMemInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(debugMemInfo)

        val runtime = Runtime.getRuntime()
        val dalvikUsedKb = (runtime.totalMemory() - runtime.freeMemory()) / 1024L
        val dalvikMaxKb = runtime.maxMemory() / 1024L
        val nativeHeapAllocatedKb = Debug.getNativeHeapAllocatedSize() / 1024L

        val procStatusText = runCatching { File("/proc/self/status").readText() }.getOrDefault("")
        val procStatus = ProcStatusParser.parse(procStatusText)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysMemInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(sysMemInfo)

        return MemoryTelemetrySnapshot(
            totalPssKb = debugMemInfo.totalPss,
            nativePssKb = debugMemInfo.nativePss,
            dalvikPssKb = debugMemInfo.dalvikPss,
            otherPssKb = debugMemInfo.otherPss,
            totalPrivateDirtyKb = debugMemInfo.totalPrivateDirty,
            totalSharedCleanKb = debugMemInfo.totalSharedClean,
            nativeHeapAllocatedKb = nativeHeapAllocatedKb,
            dalvikUsedKb = dalvikUsedKb,
            dalvikMaxKb = dalvikMaxKb,
            procStatus = procStatus,
            deviceAvailMb = sysMemInfo.availMem / (1024L * 1024L),
            deviceTotalMb = sysMemInfo.totalMem / (1024L * 1024L),
            isLowMemory = sysMemInfo.lowMemory
        )
    }
}
