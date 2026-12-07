/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.crash

import android.annotation.SuppressLint
import android.app.Application
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.instrumentation.utils.threadIdCompat
import io.opentelemetry.android.semconv.HeapAttributes.HEAP_FREE_KEY
import io.opentelemetry.android.semconv.StorageAttributes.STORAGE_FREE_KEY
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.semconv.ExceptionAttributes
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.ThreadAttributes
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.PrintWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SuppressLint("UnspecifiedRegisterReceiverFlag")
internal class CrashReportIntegrationTest {
    private lateinit var rule: OpenTelemetryRule
    private lateinit var context: Application
    private lateinit var openTelemetryRum: OpenTelemetryRum
    private lateinit var instrumentation: CrashReporterInstrumentation

    @Before
    fun setUp() {
        rule = OpenTelemetryRule.create()
        context = mockk<Application>(relaxed = true)
        openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns rule.openTelemetry
                every { clock } returns Clock.getDefault()
            }
        instrumentation = CrashReporterInstrumentation()
    }

    @Test
    fun `test crash reporter instrumentation is installed`() {
        assertEquals("java-crash", instrumentation.name)
        instrumentation.install(context, openTelemetryRum)

        val handler = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue(handler is CrashReportingExceptionHandler)
    }

    @Test
    fun `test crash reporter instrumentation is uninstalled`() {
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var delegateInvoked = false
            val customHandler =
                Thread.UncaughtExceptionHandler { _, _ ->
                    delegateInvoked = true
                }
            Thread.setDefaultUncaughtExceptionHandler(customHandler)

            instrumentation.install(context, openTelemetryRum)
            val installedHandler = Thread.getDefaultUncaughtExceptionHandler()
            assertTrue(installedHandler is CrashReportingExceptionHandler)

            instrumentation.uninstall(context, openTelemetryRum)

            // Handler remains in chain, but disabled
            assertEquals(installedHandler, Thread.getDefaultUncaughtExceptionHandler())

            // Uncaught exception after uninstall should invoke delegate but not emit telemetry
            installedHandler?.uncaughtException(Thread.currentThread(), RuntimeException("After uninstall"))
            assertTrue(delegateInvoked)
            assertTrue(rule.logRecords.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        }
    }

    @Test
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun `test uninstall unregisters runtime details broadcast receiver`() {
        val receiverSlot = slot<RuntimeDetailsExtractor>()
        every { context.registerReceiver(capture(receiverSlot), any()) } returns null

        instrumentation.install(context, openTelemetryRum)
        verify(exactly = 1) { context.registerReceiver(any(), any()) }

        instrumentation.uninstall(context, openTelemetryRum)
        verify(exactly = 1) { context.unregisterReceiver(receiverSlot.captured) }
    }

    @Test
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun `test repeated uninstall unregisters broadcast receiver only once`() {
        val receiverSlot = slot<RuntimeDetailsExtractor>()
        every { context.registerReceiver(capture(receiverSlot), any()) } returns null

        instrumentation.install(context, openTelemetryRum)
        instrumentation.uninstall(context, openTelemetryRum)
        instrumentation.uninstall(context, openTelemetryRum)

        verify(exactly = 1) { context.unregisterReceiver(receiverSlot.captured) }
    }

    @Test
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun `test repeated install while active is a safe no-op`() {
        every { context.registerReceiver(any(), any()) } returns null

        instrumentation.install(context, openTelemetryRum)
        instrumentation.install(context, openTelemetryRum)

        verify(exactly = 1) { context.registerReceiver(any(), any()) }

        instrumentation.uninstall(context, openTelemetryRum)
    }

    @Test
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun `test reinstallation does not duplicate runtime extractors or leak receivers`() {
        val receiverSlots = mutableListOf<RuntimeDetailsExtractor>()
        every { context.registerReceiver(capture(receiverSlots), any()) } returns null

        val customExtractor = mockk<EventAttributesExtractor<CrashDetails>>(relaxed = true)
        instrumentation.addAttributesExtractor(customExtractor)

        val firstFilesDir = mockk<File>(relaxed = true)
        val secondFilesDir = mockk<File>(relaxed = true)
        every { context.filesDir } returns firstFilesDir

        // First install -> uninstall cycle
        instrumentation.install(context, openTelemetryRum)
        assertEquals(1, receiverSlots.size)
        instrumentation.uninstall(context, openTelemetryRum)
        verify(exactly = 1) { context.unregisterReceiver(receiverSlots[0]) }

        // Second install cycle
        every { context.filesDir } returns secondFilesDir
        instrumentation.install(context, openTelemetryRum)
        assertEquals(2, receiverSlots.size)

        // Simulate crash
        val exc = RuntimeException("Boom")
        simulateUncaughtException(exc)

        // Verify only second installation's runtime extractor was invoked
        verify(exactly = 0) { firstFilesDir.freeSpace }
        verify(exactly = 1) { secondFilesDir.freeSpace }
        // Custom extractor called only once per crash
        verify(exactly = 1) { customExtractor.extract(any(), any()) }

        instrumentation.uninstall(context, openTelemetryRum)
        verify(exactly = 1) { context.unregisterReceiver(receiverSlots[1]) }
    }

    @Test
    fun `test uninstall before install is safe no-op`() {
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val customHandler = Thread.UncaughtExceptionHandler { _, _ -> }
            Thread.setDefaultUncaughtExceptionHandler(customHandler)

            instrumentation.uninstall(context, openTelemetryRum)
            assertEquals(customHandler, Thread.getDefaultUncaughtExceptionHandler())

            CrashReporter(emptyList()).uninstall()
            assertEquals(customHandler, Thread.getDefaultUncaughtExceptionHandler())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        }
    }

    @Test
    fun `test uninstall preserves subsequent handler chain and does not emit telemetry`() {
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var delegateInvoked = false
            instrumentation.install(context, openTelemetryRum)
            val otelHandler = Thread.getDefaultUncaughtExceptionHandler()
            assertTrue(otelHandler is CrashReportingExceptionHandler)

            val subsequentHandler =
                Thread.UncaughtExceptionHandler { t, e ->
                    delegateInvoked = true
                    otelHandler?.uncaughtException(t, e)
                }
            Thread.setDefaultUncaughtExceptionHandler(subsequentHandler)

            instrumentation.uninstall(context, openTelemetryRum)

            // Subsequent handler is still the default handler
            assertEquals(subsequentHandler, Thread.getDefaultUncaughtExceptionHandler())

            // Triggering subsequent handler calls through to otelHandler, which delegates without logging
            subsequentHandler.uncaughtException(Thread.currentThread(), RuntimeException("Subsequent crash"))
            assertTrue(delegateInvoked)
            assertTrue(rule.logRecords.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        }
    }

    @Test
    fun `test uncaught exception captured as log`() {
        val exc = IllegalStateException("Whoops")
        val log = simulateUncaughtException(exc)

        log.assertCrashCaptured(
            expectedStacktrace = exc.stackTraceToString(),
            thread = Thread.currentThread(),
            expectedExcType = "java.lang.IllegalStateException",
            expectedExcMessage = "Whoops",
        )
    }

    @Test
    fun `test exception with no message`() {
        val exc = IllegalArgumentException()
        val log = simulateUncaughtException(exc)

        log.assertCrashCaptured(
            expectedStacktrace = exc.stackTraceToString(),
            thread = Thread.currentThread(),
            expectedExcType = "java.lang.IllegalArgumentException",
        )
    }

    @Test
    fun `test java lang error`() {
        val exc = OutOfMemoryError()
        val log = simulateUncaughtException(exc)

        log.assertCrashCaptured(
            expectedStacktrace = exc.stackTraceToString(),
            thread = Thread.currentThread(),
            expectedExcType = "java.lang.OutOfMemoryError",
        )
    }

    @Test
    fun `test additional attributes extractors`() {
        instrumentation.addAttributesExtractor(CustomAttributesExtractor(mapOf("key1" to "value1")))
        instrumentation.addAttributesExtractor(CustomAttributesExtractor(mapOf("key2" to "value2")))

        val exc = IllegalArgumentException()
        val log = simulateUncaughtException(exc)

        log.assertCrashCaptured(
            expectedStacktrace = exc.stackTraceToString(),
            thread = Thread.currentThread(),
            expectedExcType = "java.lang.IllegalArgumentException",
        )
        val attributes = rule.logRecords.single().attributes
        val attrs = attributes.asMap().mapKeys { it.key.key }
        assertEquals("value1", attrs["key1"])
        assertEquals("value2", attrs["key2"])
    }

    @Test
    fun `test additional attributes extractor preserves attribute types`() {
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
        instrumentation.addAttributesExtractor { _, _ -> extracted }

        val log = simulateUncaughtException(IllegalArgumentException())

        assertThat(log.attributes.asMap()).containsAllEntriesOf(extracted.asMap())
    }

    @Test
    fun `test stackoverflow behavior`() {
        val maxDepth = 1_000
        val extraDepth = 200
        val depth = maxDepth + extraDepth

        val exc = generateLargeStacktraceException(depth)
        val log = simulateUncaughtException(exc)

        val originalStackTrace = exc.stackTraceToString()
        val truncatedStackTrace =
            originalStackTrace
                .lines()
                .take(1000)
                .joinToString(System.lineSeparator(), postfix = System.lineSeparator())

        log.assertCrashCaptured(
            expectedStacktrace = truncatedStackTrace,
            thread = Thread.currentThread(),
            expectedExcType = exc.javaClass.name,
        )
    }

    @Test
    fun `test zero length stacktrace handled correctly`() {
        val exc = ZeroLengthStackTraceException()
        val log = simulateUncaughtException(exc)

        log.assertCrashCaptured(
            expectedStacktrace = "",
            thread = Thread.currentThread(),
            expectedExcType = exc.javaClass.name,
        )
    }

    @Test
    fun `test previous handler invoked if set`() {
        var invoked = false
        Thread.setDefaultUncaughtExceptionHandler { _, _ ->
            invoked = true
        }
        val exc = IllegalArgumentException()
        simulateUncaughtException(exc)
        assertTrue(invoked)
    }

    @Test
    fun `test uncaught exception on different thread`() {
        val exc = IllegalArgumentException()
        lateinit var thread: Thread
        val latch = CountDownLatch(1)

        Executors.newSingleThreadExecutor().submit {
            simulateUncaughtException(exc)
            thread = Thread.currentThread()
            latch.countDown()
        }
        latch.await(100, TimeUnit.MILLISECONDS)

        val log = rule.logRecords.single()
        log.assertCrashCaptured(
            expectedStacktrace = exc.stackTraceToString(),
            thread = thread,
            expectedExcType = "java.lang.IllegalArgumentException",
        )
    }

    @Test(expected = OutOfMemoryError::class)
    fun `test crash in crash handler throws and terminates process`() {
        val exc = ThrowingException()
        simulateUncaughtException(exc)
    }

    /**
     * Simulates an uncaught exception on the current thread and returns the log record
     * from [FakeLogRecordExporter]
     */
    private fun simulateUncaughtException(throwable: Throwable): LogRecordData {
        val rum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns rule.openTelemetry
                every { clock } returns Clock.getDefault()
            }
        instrumentation.install(context, rum)
        val handler = checkNotNull(Thread.getDefaultUncaughtExceptionHandler())
        val thread = Thread.currentThread()
        handler.uncaughtException(thread, throwable)
        return rule.logRecords.single()
    }

    /**
     * Asserts that a log record was created with the expected crash details.
     */
    private fun LogRecordData.assertCrashCaptured(
        expectedStacktrace: String,
        thread: Thread,
        expectedExcType: String,
        expectedExcMessage: String? = null,
    ) {
        assertEquals("app.crash", eventName)
        assertEquals(Severity.UNDEFINED_SEVERITY_NUMBER, severity)

        val attrs = attributes.asMap().mapKeys { it.key.key }
        assertEquals(expectedStacktrace, attrs[ExceptionAttributes.EXCEPTION_STACKTRACE])
        assertEquals(expectedExcType, attrs[ExceptionAttributes.EXCEPTION_TYPE])
        assertEquals(expectedExcMessage, attrs[ExceptionAttributes.EXCEPTION_MESSAGE])
        assertEquals(thread.threadIdCompat, attrs[ThreadAttributes.THREAD_ID])
        assertEquals(thread.name, attrs[ThreadAttributes.THREAD_NAME])
        assertNotNull(attributes.get(HEAP_FREE_KEY))
        assertNotNull(attributes.get(STORAGE_FREE_KEY))
    }

    private fun generateLargeStacktraceException(depth: Int = 1000): Throwable {
        if (depth <= 0) {
            return IllegalStateException()
        }
        return generateLargeStacktraceException(depth - 1)
    }

    private class ZeroLengthStackTraceException : RuntimeException() {
        override fun printStackTrace(s: PrintWriter) {
            // no-op
        }
    }

    private class ThrowingException : RuntimeException() {
        override fun printStackTrace(s: PrintWriter): Unit = throw OutOfMemoryError()
    }

    private class CustomAttributesExtractor(
        private val map: Map<String, String>,
    ) : EventAttributesExtractor<CrashDetails> {
        override fun extract(
            parentContext: Context,
            subject: CrashDetails,
        ): Attributes {
            val builder = Attributes.builder()
            map.forEach {
                builder.put(AttributeKey.stringKey(it.key), it.value)
            }
            return builder.build()
        }
    }
}
