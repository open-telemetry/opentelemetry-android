/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.opentelemetry.android.internal.SessionSnapshot
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_COUNT_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_BASIS_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.api.common.Attributes
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.atomic.AtomicLong

/**
 * Emits an `app.vitals` event every [interval] while the app is visible, with the CPU use over
 * that window and the memory in use at its end, and one with memory only [memoryDelay] after the
 * app becomes visible.
 *
 * A window that the app spent partly hidden is discarded. A window longer than twice the interval,
 * as after the process was suspended, loses its CPU reading, and the next window starts at once.
 *
 * Each visible period is a generation. Lifecycle callbacks end the current one at once, on their
 * own thread, so a task already queued or running on [scheduler] emits nothing for a period that
 * has ended. All other state is confined to [scheduler], which must be single-threaded.
 */
internal class PeriodicVitals(
    private val processReader: ProcessReader,
    private val scheduler: ScheduledExecutorService,
    private val interval: Long,
    private val memoryDelay: Long,
    private val snapshot: () -> SessionSnapshot,
    private val emit: (Attributes, SessionSnapshot) -> Unit,
) : ApplicationStateListener {
    @Volatile
    private var stopped = false
    private val generation = AtomicLong()
    private var windowStart: CpuSample? = null
    private val pending = mutableListOf<Future<*>>()

    override fun onApplicationForegrounded() {
        val visible = generation.incrementAndGet()
        submit { start(visible) }
    }

    override fun onApplicationBackgrounded() {
        generation.incrementAndGet()
        submit(::cancelPending)
    }

    fun stop() {
        stopped = true
        onApplicationBackgrounded()
    }

    private fun isCurrent(visible: Long) = !stopped && generation.get() == visible

    private fun start(visible: Long) {
        cancelPending()
        if (!isCurrent(visible)) return
        windowStart = processReader.sampleCpu()
        pending += scheduler.schedule(Runnable { emitIfCurrent(visible, cpu = null) }, memoryDelay, NANOSECONDS)
        scheduleTick(visible)
    }

    private fun cancelPending() {
        windowStart = null
        pending.forEach { it.cancel(false) }
        pending.clear()
    }

    private fun scheduleTick(visible: Long) {
        pending.removeAll { it.isDone }
        pending += scheduler.schedule(Runnable { tick(visible) }, interval, NANOSECONDS)
    }

    private fun tick(visible: Long) {
        if (!isCurrent(visible)) return
        val end = processReader.sampleCpu()
        val windowEnd = snapshot()
        val cpu = CpuReading.between(windowStart, end, processReader.processorCount(), maximumWindow = 2 * interval)
        windowStart = end
        scheduleTick(visible)
        emitIfCurrent(visible, cpu, windowEnd)
    }

    private fun emitIfCurrent(
        visible: Long,
        cpu: CpuReading?,
        windowEnd: SessionSnapshot? = null,
    ) {
        if (!isCurrent(visible)) return
        val memory = processReader.residentSetSize()
        val sample = windowEnd ?: snapshot()
        if (!isCurrent(visible) || (cpu == null && memory == null)) return
        val attributes = Attributes.builder()
        cpu?.let {
            it.writeCpu(attributes::put)
            attributes.put(PROCESS_CPU_COUNT_KEY, it.processorCount.toLong())
        }
        memory?.let { attributes.put(PROCESS_MEMORY_USAGE_KEY, it).put(PROCESS_MEMORY_BASIS_KEY, "rss") }
        emit(attributes.build(), sample)
    }

    private fun submit(task: () -> Unit) {
        try {
            scheduler.execute(task)
        } catch (_: RejectedExecutionException) {
            // Shut down.
        }
    }
}
