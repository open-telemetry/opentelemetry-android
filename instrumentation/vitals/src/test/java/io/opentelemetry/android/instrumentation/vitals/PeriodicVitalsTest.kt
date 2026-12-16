/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.internal.SessionSnapshot
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_AVAILABLE_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_COUNT_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_USED_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_UTILIZATION_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_BASIS_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.api.common.Attributes
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

class PeriodicVitalsTest {
    private val reader = FakeProcessReader()
    private val events = mutableListOf<Pair<Long, Attributes>>()
    private val tasks = mutableListOf<Task>()

    private class Task(
        val due: Long,
        val runnable: Runnable,
    ) {
        var cancelled = false
    }

    private val scheduler =
        mockk<ScheduledExecutorService> {
            every { execute(any()) } answers { firstArg<Runnable>().run() }
            every { schedule(any<Runnable>(), any(), any()) } answers {
                val task = Task(reader.time + thirdArg<TimeUnit>().toNanos(secondArg()), firstArg())
                tasks += task
                mockk<ScheduledFuture<*>> {
                    every { cancel(any()) } answers {
                        task.cancelled = true
                        true
                    }
                    every { isDone } answers { task.cancelled || task !in tasks }
                }
            }
        }

    private var sessionId: String? = null
    private val sampledSessions = mutableListOf<String?>()
    private val periodic =
        PeriodicVitals(reader, scheduler, SECONDS.toNanos(30), SECONDS.toNanos(2), {
            SessionSnapshot(reader.now(), sessionId)
        }) { attributes, sample ->
            events += sample.timestamp to attributes
            sampledSessions += sample.id
        }

    /** Runs due tasks while moving the clock forward, with the process [busy] of each second. */
    private fun advance(
        seconds: Long,
        busy: Double = 0.0,
    ) {
        val end = reader.time + SECONDS.toNanos(seconds)
        while (true) {
            val next = tasks.filter { !it.cancelled && it.due <= end }.minByOrNull { it.due } ?: break
            val step = MILLISECONDS.convert(next.due - reader.time, TimeUnit.NANOSECONDS).coerceAtLeast(0)
            reader.advance(step, (step * busy).toLong())
            tasks -= next
            next.runnable.run()
        }
        val rest = MILLISECONDS.convert(end - reader.time, TimeUnit.NANOSECONDS)
        reader.advance(rest, (rest * busy).toLong())
    }

    @Test
    fun `emits memory after two seconds and both readings every interval while visible`() {
        periodic.onApplicationForegrounded()
        advance(61, busy = 1.0)

        assertThat(events.map { it.first }).containsExactly(SECONDS.toNanos(2), SECONDS.toNanos(30), SECONDS.toNanos(60))
        val (memoryOnly, tick) = events.map { it.second }
        assertThat(memoryOnly.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(memoryOnly.get(PROCESS_MEMORY_BASIS_KEY)).isEqualTo("rss")
        assertThat(memoryOnly.get(PROCESS_CPU_COUNT_KEY)).isNull()
        assertThat(tick.get(PROCESS_MEMORY_BASIS_KEY)).isEqualTo("rss")
        assertThat(memoryOnly.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(tick.get(PROCESS_CPU_UTILIZATION_KEY)).isCloseTo(0.25, within(1e-9))
        assertThat(tick.get(PROCESS_CPU_USED_TIME_KEY)).isCloseTo(30.0, within(1e-9))
        assertThat(tick.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isCloseTo(120.0, within(1e-9))
        assertThat(tick.get(PROCESS_CPU_COUNT_KEY)).isEqualTo(4L)
        assertThat(tick.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
    }

    @Test
    fun `discards the window when the app is hidden and starts a new one when visible`() {
        periodic.onApplicationForegrounded()
        advance(1)
        periodic.onApplicationBackgrounded()
        advance(100)
        assertThat(events).isEmpty()

        periodic.onApplicationForegrounded()
        advance(30)
        assertThat(events.map { it.first }).containsExactly(SECONDS.toNanos(103), SECONDS.toNanos(131))
        assertThat(events.last().second.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isCloseTo(120.0, within(1e-9))
    }

    @Test
    fun `drops CPU only from a window longer than twice the interval`() {
        periodic.onApplicationForegrounded()
        advance(3)
        // The process was suspended: the clock jumps past the tick without running it.
        reader.advance(SECONDS.toMillis(70))
        advance(0)
        advance(30)

        val (late, next) = events.drop(1).map { it.second }
        assertThat(late.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(late.get(PROCESS_MEMORY_USAGE_KEY)).isNotNull()
        assertThat(next.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isCloseTo(120.0, within(1e-9))
    }

    @Test
    fun `emits nothing when no reading is available`() {
        reader.cpuTime = null
        reader.rss = null
        periodic.onApplicationForegrounded()
        advance(60)

        assertThat(events).isEmpty()
    }

    @Test
    fun `emits nothing for a window the app was hidden in while it was being read`() {
        periodic.onApplicationForegrounded()
        advance(3)
        reader.onRssRead = { periodic.onApplicationBackgrounded() }
        advance(30)

        assertThat(events).hasSize(1)
    }

    @Test
    fun `stop during a reading drops the event and prevents further visits`() {
        periodic.onApplicationForegrounded()
        reader.onRssRead = periodic::stop
        advance(3)
        periodic.onApplicationForegrounded()
        advance(60)
        assertThat(events).isEmpty()
        assertThat(reader.rssReads).isEqualTo(1)
    }

    @Test
    fun `a rotation during the memory read cannot move a CPU window to a new session`() {
        periodic.onApplicationForegrounded()
        advance(2)
        sessionId = "first"
        reader.onRssRead = {
            reader.advance(100)
            sessionId = "second"
        }
        advance(58)

        assertThat(sampledSessions).containsExactly(null, "first", "second")
        assertThat(events[1].first).isEqualTo(SECONDS.toNanos(30))
    }

    @Test
    fun `timestamps the initial memory read and the end of the CPU window`() {
        reader.onRssRead = { reader.advance(100) }
        periodic.onApplicationForegrounded()
        advance(61)
        assertThat(events.map { it.first }).containsExactly(MILLISECONDS.toNanos(2100), SECONDS.toNanos(30), SECONDS.toNanos(60))
    }

    @Test
    fun `emits CPU alone when memory cannot be read`() {
        reader.rss = null
        periodic.onApplicationForegrounded()
        advance(30)
        val attributes = events.single().second
        assertThat(attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.0)
        assertThat(attributes.get(PROCESS_MEMORY_BASIS_KEY)).isNull()
    }

    @Test
    fun `ignores lifecycle callbacks after the scheduler shuts down`() {
        periodic.stop()
        every { scheduler.execute(any()) } throws RejectedExecutionException()

        periodic.onApplicationForegrounded()
        periodic.onApplicationBackgrounded()

        assertThat(tasks).isEmpty()
        assertThat(events).isEmpty()
    }

    @Test
    fun `restarts on a repeated foreground`() {
        periodic.onApplicationForegrounded()
        periodic.onApplicationForegrounded()
        advance(30)

        assertThat(events).hasSize(2)
    }
}
