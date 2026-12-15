/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.os.Looper
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

/**
 * Reads the process's CPU and memory use for the processors to stamp. Readings are taken on
 * demand and reused for [EXPIRATION]. No timer runs.
 *
 * The CPU reading is a system call, taken on the calling thread. The memory reading reads a file.
 * Off the main thread it is taken on the calling thread, so it is at most [EXPIRATION] old. On the
 * main thread it is never taken: telemetry there gets the last reading, if at most [MAXIMUM_AGE]
 * old, and asks [backgroundExecutor] for a new one without waiting.
 */
internal class VitalsManager(
    private val processReader: ProcessReader,
    private val backgroundExecutor: Executor,
    private val isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
) {
    private val lock = Any()
    private var cpuAttempt: Long
    private var cpuWindowStart: CpuSample?
    private var cpuReading: CpuReading? = null
    private var memoryReadStart: Long? = null
    private var keptMemoryReadStart = Long.MIN_VALUE
    private var isMemoryRefreshQueued = false
    private var memory: MemorySample? = null

    private class MemorySample(
        val time: Long,
        val bytes: Long,
    )

    init {
        cpuWindowStart = processReader.sampleCpu()
        cpuAttempt = cpuWindowStart?.time ?: processReader.now()
    }

    /** The process's CPU use since the last measurement, or null. */
    val cpu: CpuReading?
        get() =
            synchronized(lock) {
                val now = processReader.now()
                if (now - cpuAttempt >= EXPIRATION) {
                    cpuAttempt = now
                    val end = processReader.sampleCpu()
                    cpuReading = CpuReading.between(cpuWindowStart, end, processReader.processorCount(), MAXIMUM_AGE)
                    cpuWindowStart = end
                }
                cpuReading
            }

    /** The process's resident set size in bytes, or null. */
    val memoryUsage: Long?
        get() = if (isMainThread()) cachedMemoryRefreshingInBackground() else freshMemory()

    private fun cachedMemoryRefreshingInBackground(): Long? {
        val now = processReader.now()
        val shouldQueue =
            synchronized(lock) {
                (!isMemoryRefreshQueued && isMemoryReadDue(now)).also { if (it) isMemoryRefreshQueued = true }
            }
        if (shouldQueue) {
            try {
                backgroundExecutor.execute {
                    try {
                        claimMemoryRead()?.let(::readMemory)
                    } finally {
                        synchronized(lock) { isMemoryRefreshQueued = false }
                    }
                }
            } catch (_: RejectedExecutionException) {
                synchronized(lock) { isMemoryRefreshQueued = false }
            }
        }
        return memoryNoOlderThan(MAXIMUM_AGE)
    }

    /** Reads on the calling thread unless a read started under [EXPIRATION] ago. */
    private fun freshMemory(): Long? {
        claimMemoryRead()?.let(::readMemory)
        return memoryNoOlderThan(EXPIRATION)
    }

    private fun isMemoryReadDue(now: Long): Boolean = memoryReadStart.let { it == null || now - it >= EXPIRATION }

    /** The start of a new read, or null if one started under [EXPIRATION] ago. */
    private fun claimMemoryRead(): Long? =
        synchronized(lock) {
            processReader.now().takeIf(::isMemoryReadDue)?.also { memoryReadStart = it }
        }

    /**
     * Reads memory and keeps the result, a failed read as none, unless a read that started later
     * has already been kept: two reads can overlap, one queued and one on a calling thread.
     */
    private fun readMemory(start: Long) {
        val bytes = processReader.residentSetSize()
        synchronized(lock) {
            if (start >= keptMemoryReadStart) {
                keptMemoryReadStart = start
                memory = bytes?.let { MemorySample(start, it) }
            }
        }
    }

    private fun memoryNoOlderThan(age: Long): Long? = synchronized(lock) { memory?.takeIf { processReader.now() - it.time <= age }?.bytes }

    internal companion object {
        /** How long a reading is reused, and the CPU window's length, in nanoseconds. */
        val EXPIRATION: Long = SECONDS.toNanos(1)

        /**
         * The longest CPU window reported, and the oldest memory reading stamped on the main
         * thread. Past it a value says more about the time nothing was read, such as while the
         * app was in the background, than about now.
         */
        val MAXIMUM_AGE: Long = MILLISECONDS.toNanos(60_000)
    }
}
