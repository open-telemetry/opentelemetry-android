/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class, IncubatingApi::class)

package io.opentelemetry.android.instrumentation.anr

import android.os.Handler
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.semconv.events.DeviceAnrEvent.Companion.DEVICE_ANR_EVENT_NAME
import io.opentelemetry.android.test.common.openTelemetryKotlin
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.ThreadAttributes.THREAD_NAME
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class AnrWatcherTest {
    @get:Rule
    val otelTesting: OpenTelemetryRule = OpenTelemetryRule.create()

    private lateinit var handler: Handler
    private lateinit var mainThread: Thread
    private lateinit var logger: Logger

    @Before
    fun setup() {
        handler = mockk()
        mainThread = Thread.currentThread()
        logger = otelTesting.openTelemetryKotlin.loggerProvider.getLogger("test")
    }

    @Test
    fun mainThreadDisappearing() {
        val anrWatcher = AnrWatcher(handler, mainThread, logger)
        for (i in 0..4) {
            every { handler.post(any()) } returns false
            anrWatcher.run()
        }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun noAnr() {
        val anrWatcher = AnrWatcher(handler, mainThread, logger)
        for (i in 0..4) {
            every { handler.post(any()) } answers {
                val callback = it.invocation.args[0] as Runnable
                callback.run()
                true
            }

            anrWatcher.run()
        }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun noAnr_temporaryPause() {
        val anrWatcher = AnrWatcher(handler, mainThread, logger)
        for (i in 0..4) {
            val index = i
            every { handler.post(any()) } answers {
                val callback = it.invocation.args[0] as Runnable
                // have it fail once
                if (index != 3) {
                    callback.run()
                }
                true
            }
            anrWatcher.run()
        }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun noAnr_mainThreadCrashed() {
        val handlingCrash = CountDownLatch(1)
        val dialogClosed = CountDownLatch(1)
        // Android's own handler blocks like this until the crash dialog is closed
        val crashedThread =
            thread(start = false) { throw IllegalStateException("boom") }.apply {
                setUncaughtExceptionHandler { _, _ ->
                    handlingCrash.countDown()
                    dialogClosed.await()
                }
                start()
            }
        handlingCrash.await()
        every { handler.post(any()) } returns true
        val anrWatcher = AnrWatcher(handler, crashedThread, logger, emptyList(), 1)

        for (i in 0..4) {
            anrWatcher.run()
        }
        dialogClosed.countDown()

        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun noAnr_mainThreadCrashed_beforeApi26() {
        val crashedThread =
            object : Thread() {
                override fun getStackTrace() =
                    arrayOf(
                        StackTraceElement("com.example.CrashHandler", "uncaughtException", "CrashHandler.kt", 1),
                        StackTraceElement("java.lang.ThreadGroup", "uncaughtException", "ThreadGroup.java", 1),
                    )
            }
        every { handler.post(any()) } returns true
        val anrWatcher = AnrWatcher(handler, crashedThread, logger, emptyList(), 1)

        for (i in 0..4) {
            anrWatcher.run()
        }

        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun anr_detected() {
        val anrWatcher = AnrWatcher(handler, mainThread, logger, emptyList(), 1)
        every { handler.post(any()) } returns true

        for (i in 0..4) {
            anrWatcher.run()
        }
        assertThat(otelTesting.logRecords).hasSize(1)
        val record = otelTesting.logRecords.single()
        assertThat(record.eventName).isEqualTo(DEVICE_ANR_EVENT_NAME)
        assertThat(record.attributes.get(AttributeKey.stringKey(THREAD_NAME))).isEqualTo(mainThread.name)
        assertThat(record.attributes.get(AttributeKey.stringKey(EXCEPTION_STACKTRACE))).isNotEmpty()

        for (i in 0..3) {
            anrWatcher.run()
        }
        // Still just the 1 time
        assertThat(otelTesting.logRecords).hasSize(1)

        anrWatcher.run()

        assertThat(otelTesting.logRecords).hasSize(2)
        assertThat(otelTesting.logRecords.map { it.eventName }).containsOnly(DEVICE_ANR_EVENT_NAME)
    }

    @Test
    fun anr_detected_emptyStackTrace() {
        // a thread that was never started has no stack trace
        val anrWatcher = AnrWatcher(handler, Thread(), logger, emptyList(), 1)
        every { handler.post(any()) } returns true

        for (i in 0..4) {
            anrWatcher.run()
        }

        assertThat(otelTesting.logRecords.map { it.eventName }).containsExactly(DEVICE_ANR_EVENT_NAME)
    }

    @Test
    fun anr_extractorAttributesIncluded() {
        val extracted =
            Attributes
                .builder()
                .put("string", "value")
                .put("boolean", true)
                .put("long", 42L)
                .put("double", 1.5)
                .put(AttributeKey.stringArrayKey("strings"), listOf("a", "b"))
                .put(AttributeKey.booleanArrayKey("booleans"), listOf(true, false))
                .put(AttributeKey.longArrayKey("longs"), listOf(1L, 2L))
                .put(AttributeKey.doubleArrayKey("doubles"), listOf(1.5, 2.5))
                .build()
        val extractor = EventAttributesExtractor<Array<StackTraceElement>> { _, _ -> extracted }
        val anrWatcher = AnrWatcher(handler, mainThread, logger, listOf(extractor), 1)
        every { handler.post(any()) } returns true

        for (i in 0..4) {
            anrWatcher.run()
        }

        val attributes =
            otelTesting.logRecords
                .single()
                .attributes
                .asMap()
        assertThat(attributes).containsAllEntriesOf(extracted.asMap())
    }

    @Test
    fun anr_extractorThrows_doesNotPropagateAndKeepsWatching() {
        var calls = 0
        val extractor =
            EventAttributesExtractor<Array<StackTraceElement>> { _, _ ->
                calls++
                check(calls > 1) { "boom" }
                Attributes.empty()
            }
        val anrWatcher = AnrWatcher(handler, mainThread, logger, listOf(extractor), 1)
        every { handler.post(any()) } returns true

        // first detection cycle: the extractor throws, nothing is emitted and run() does not throw
        for (i in 0..4) {
            anrWatcher.run()
        }
        assertThat(calls).isEqualTo(1)
        assertThat(otelTesting.logRecords).isEmpty()

        // the counter was reset, so four more polls are not enough for another detection
        for (i in 0..3) {
            anrWatcher.run()
        }
        assertThat(calls).isEqualTo(1)
        assertThat(otelTesting.logRecords).isEmpty()

        // the fifth poll completes the next cycle and the event is emitted
        anrWatcher.run()
        assertThat(calls).isEqualTo(2)
        assertThat(otelTesting.logRecords).hasSize(1)
    }
}
