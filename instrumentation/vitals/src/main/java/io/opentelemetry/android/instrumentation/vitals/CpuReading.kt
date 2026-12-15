/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

/** The process's CPU use over one window, in seconds. */
internal class CpuReading(
    val usedTime: Double,
    val availableTime: Double,
    val processorCount: Int,
) {
    val utilization: Double get() = usedTime / availableTime

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0

        /**
         * The CPU use between two samples, or null when either is missing, the window is empty or
         * longer than [maximumWindow], or the result is out of range, as when the CPU count
         * changed during the window.
         */
        fun between(
            start: CpuSample?,
            end: CpuSample?,
            processorCount: Int,
            maximumWindow: Long,
        ): CpuReading? {
            if (start == null || end == null || processorCount < 1) return null
            if (end.cpuTime < start.cpuTime) return null
            val elapsed = end.time - start.time
            if (elapsed <= 0 || elapsed > maximumWindow) return null
            val reading =
                CpuReading(
                    usedTime = (end.cpuTime - start.cpuTime) / NANOS_PER_SECOND,
                    availableTime = elapsed / NANOS_PER_SECOND * processorCount,
                    processorCount = processorCount,
                )
            return reading.takeIf { it.utilization in 0.0..1.0 }
        }
    }
}

/** Process CPU time at a moment, both in nanoseconds. */
internal class CpuSample(
    val time: Long,
    val cpuTime: Long,
)

internal fun ProcessReader.sampleCpu(): CpuSample? {
    val time = now()
    return cpuTime()?.let { CpuSample(time, it) }
}
