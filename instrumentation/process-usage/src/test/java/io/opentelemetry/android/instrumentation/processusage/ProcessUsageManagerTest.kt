/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.SECONDS

class ProcessUsageManagerTest {
    private val reader = FakeProcessReader()
    private val queued = mutableListOf<Runnable>()
    private val executor = Executor { queued += it }
    private var onMainThread = false

    private fun manager() = ProcessUsageManager(reader, executor) { onMainThread }

    @Test
    fun `reads memory on the calling thread off the main thread`() {
        val manager = manager()

        assertThat(manager.memoryUsage).isEqualTo(100L * 1024 * 1024)
        assertThat(queued).isEmpty()

        reader.rss = 200
        reader.advance(millis = 500)
        assertThat(manager.memoryUsage).isEqualTo(100L * 1024 * 1024)
        reader.advance(millis = 500)
        assertThat(manager.memoryUsage).isEqualTo(200)
        assertThat(reader.rssReads).isEqualTo(2)
    }

    @Test
    fun `never reads memory on the main thread`() {
        onMainThread = true
        val manager = manager()

        assertThat(manager.memoryUsage).isNull()
        assertThat(manager.memoryUsage).isNull()
        assertThat(reader.rssReads).isEqualTo(0)
        assertThat(queued).hasSize(1)

        queued.removeAt(0).run()
        assertThat(manager.memoryUsage).isEqualTo(100L * 1024 * 1024)

        reader.rss = 200
        reader.advance(millis = 1000)
        assertThat(manager.memoryUsage).isEqualTo(100L * 1024 * 1024)
        assertThat(reader.rssReads).isEqualTo(1)
        queued.single().run()
        assertThat(manager.memoryUsage).isEqualTo(200)
    }

    @Test
    fun `retries a rejected memory refresh without reading on the main thread`() {
        var reject = true
        val rejectFirst =
            Executor { task ->
                if (reject) throw RejectedExecutionException()
                queued += task
            }
        val manager = ProcessUsageManager(reader, rejectFirst) { true }

        assertThat(manager.memoryUsage).isNull()
        reject = false
        assertThat(manager.memoryUsage).isNull()
        assertThat(reader.rssReads).isZero()
        queued.single().run()
        assertThat(manager.memoryUsage).isEqualTo(reader.rss)
    }

    @Test
    fun `stops stamping a memory reading older than a minute on the main thread`() {
        val manager = manager()
        assertThat(manager.memoryUsage).isNotNull()

        onMainThread = true
        reader.advance(millis = 61_000)

        assertThat(manager.memoryUsage).isNull()
        assertThat(queued).hasSize(1)
    }

    @Test
    fun `reads memory off the main thread even while a background refresh is queued`() {
        val manager = manager()
        onMainThread = true
        assertThat(manager.memoryUsage).isNull()
        assertThat(queued).hasSize(1)

        onMainThread = false
        assertThat(manager.memoryUsage).isEqualTo(100L * 1024 * 1024)
        assertThat(reader.rssReads).isEqualTo(1)

        // The queued refresh finds a read under a second old and doesn't read again.
        queued.removeAt(0).run()
        assertThat(reader.rssReads).isEqualTo(1)
    }

    @Test
    fun `keeps the later of two overlapping reads, even over an earlier failed one`() {
        val manager = manager()
        onMainThread = true
        manager.memoryUsage
        reader.advance(millis = 1000)
        reader.rss = null
        var overlapping = true
        // While the queued read runs, a span off the main thread reads too, and finishes first.
        reader.onRssRead = {
            if (overlapping) {
                overlapping = false
                onMainThread = false
                reader.advance(millis = 1000)
                reader.rss = 2
                assertThat(manager.memoryUsage).isEqualTo(2)
                reader.rss = null
            }
        }
        queued.removeAt(0).run()

        assertThat(manager.memoryUsage).isEqualTo(2)
    }

    @Test
    fun `keeps no memory reading when the read fails`() {
        val manager = manager()
        assertThat(manager.memoryUsage).isNotNull()

        reader.rss = null
        reader.advance(millis = 1000)
        assertThat(manager.memoryUsage).isNull()
    }

    @Test
    fun `main thread can use cached memory while the worker is blocked reading RSS`() {
        val manager = manager()
        reader.rss = 100
        assertThat(manager.memoryUsage).isEqualTo(100)

        onMainThread = true
        reader.advance(millis = 1000)
        reader.rss = 200
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        reader.onRssRead = {
            reading.countDown()
            check(release.await(5, SECONDS))
        }
        assertThat(manager.memoryUsage).isEqualTo(100)
        val refresh = FutureTask(queued.single(), Unit)
        Thread(refresh).start()
        try {
            assertThat(reading.await(5, SECONDS)).isTrue()
            assertThat(manager.memoryUsage).isEqualTo(100)
        } finally {
            release.countDown()
            refresh.get(5, SECONDS)
        }
        assertThat(manager.memoryUsage).isEqualTo(200)
    }

    @Test
    fun `a concurrent reader uses the last memory sample for at most a minute`() {
        val manager = manager()
        reader.rss = 100
        assertThat(manager.memoryUsage).isEqualTo(100)

        reader.advance(millis = 1500)
        reader.rss = 200
        reader.onRssRead = { assertThat(manager.memoryUsage).isEqualTo(100) }
        assertThat(manager.memoryUsage).isEqualTo(200)

        reader.advance(millis = 61_000)
        reader.rss = 300
        reader.onRssRead = { assertThat(manager.memoryUsage).isNull() }
        assertThat(manager.memoryUsage).isEqualTo(300)
        assertThat(reader.rssReads).isEqualTo(3)
    }
}
