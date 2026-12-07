package io.github.premkumar4701.dailytool.telemetry

import android.content.Context
import io.github.premkumar4701.dailytool.telemetry.model.MemoryTelemetrySnapshot

/**
 * Contract for capturing app and device memory telemetry snapshots.
 */
interface MemoryTelemetryCollector {
    fun capture(context: Context): MemoryTelemetrySnapshot
}
