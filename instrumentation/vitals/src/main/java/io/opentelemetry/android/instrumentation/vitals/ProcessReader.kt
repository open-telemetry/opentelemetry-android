/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.os.Process
import android.os.SystemClock
import java.io.File
import java.io.IOException

/** Reads this process's use of the device. */
internal interface ProcessReader {
    /** Nanoseconds on a clock that keeps counting while the device sleeps. */
    fun now(): Long

    /** CPU time, user and system, of every thread the process has had, in nanoseconds. */
    fun cpuTime(): Long?

    /** The CPUs available to the process. */
    fun processorCount(): Int

    /** The process's resident set size, in bytes. Reads a file, so call it off the main thread. */
    fun residentSetSize(): Long?
}

internal class SystemProcessReader(
    private val status: File = File("/proc/self/status"),
) : ProcessReader {
    override fun now(): Long = SystemClock.elapsedRealtimeNanos()

    // clock_gettime(CLOCK_PROCESS_CPUTIME_ID), in milliseconds: no file read, safe on any thread.
    override fun cpuTime(): Long? = Process.getElapsedCpuTime().takeIf { it > 0 }?.let { it * NANOS_PER_MILLI }

    override fun processorCount(): Int = Runtime.getRuntime().availableProcessors()

    override fun residentSetSize(): Long? =
        try {
            status.useLines { lines -> lines.firstOrNull { it.startsWith("VmRSS:") } }?.let(::parseKilobytes)
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        }

    private fun parseKilobytes(line: String): Long? {
        val parts = line.substringAfter(':').trim().split(WHITESPACE)
        if (parts.size != 2 || parts[1] != "kB") return null
        return parts[0].toLongOrNull()?.takeIf { it > 0 }?.times(BYTES_PER_KILOBYTE)
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val BYTES_PER_KILOBYTE = 1024L
        val WHITESPACE = Regex("\\s+")
    }
}
