/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package io.opentelemetry.android.instrumentation.startup

import io.mockk.called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_ANR_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_CRASH_REPORTER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_JANK_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_NET_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_NET_PROVIDER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_SPAN_EXPORTER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_STARTED
import io.opentelemetry.android.semconv.SpanAttributes.SPAN_EXPORTER_KEY
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.Value
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.toOtelKotlinApi
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.trace.export.SpanExporter
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.function.Consumer
import java.util.function.Supplier

class SdkInitializationEventsTest {
    @Test
    fun `test all events`() {
        val now = System.currentTimeMillis()
        val fakeTime = AtomicLong(now)
        val clock: Supplier<Instant> =
            Supplier {
                Instant.ofEpochMilli(fakeTime.getAndAdd(50))
            }
        val seen: MutableList<ReadWriteLogRecord> = ArrayList()
        val exporter = mockk<SpanExporter>()
        val processor = mockk<LogRecordProcessor>()
        val loggerProvider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(processor)
                .build()
        val sdk =
            OpenTelemetrySdk
                .builder()
                .setLoggerProvider(loggerProvider)
                .build()
        every { processor.onEmit(any(), any()) }.answers {
            seen.add(it.invocation.args[1] as ReadWriteLogRecord)
        }
        every { exporter.toString() }.returns("com.cool.Exporter")

        val events = SdkInitializationEvents(clock)

        events.sdkInitializationStarted()
        events.anrMonitorInitialized()
        events.crashReportingInitialized()
        events.currentNetworkProviderInitialized()
        events.networkMonitorInitialized()
        events.slowRenderingDetectorInitialized()

        verify { listOf(processor) wasNot called }
        verify(exactly = 0) { exporter.export(any()) }

        events.finish(sdk.toOtelKotlinApi())
        events.spanExporterInitialized(exporter)

        assertThat(seen).satisfiesExactly(
            time(now).named(INIT_EVENT_STARTED),
            time(now + 50).named(INIT_EVENT_ANR_MONITOR),
            time(now + 100).named(INIT_EVENT_CRASH_REPORTER),
            time(now + 150).named(INIT_EVENT_NET_PROVIDER),
            time(now + 200).named(INIT_EVENT_NET_MONITOR),
            time(now + 250).named(INIT_EVENT_JANK_MONITOR),
            time(now + 300).named(INIT_EVENT_SPAN_EXPORTER).withAttributes(
                SPAN_EXPORTER_KEY,
                "com.cool.Exporter",
            ),
        )
    }

    private fun time(timeMs: Long): EventAssert = EventAssert(TimeUnit.MILLISECONDS.toNanos(timeMs))

    class EventAssert(
        private val timeNs: Long,
    ) : Consumer<ReadWriteLogRecord> {
        private lateinit var name: String
        private val body: Value<*>? = null
        private var attrs: Attributes? = null

        override fun accept(log: ReadWriteLogRecord) {
            val logData = log.toLogRecordData()
            assertThat(logData.timestampEpochNanos).isEqualTo(timeNs)
            assertThat(logData).hasEventName(name)
            if (body == null) {
                assertThat(logData.bodyValue).isNull()
            } else {
                assertThat(logData.bodyValue).isNotNull()
            }
            if (attrs != null) {
                assertThat(logData.attributes).isEqualTo(attrs)
            }
        }

        fun named(name: String): EventAssert {
            this.name = name
            return this
        }

        fun withAttributes(
            key: AttributeKey<String>,
            value: String,
        ): EventAssert {
            attrs = Attributes.of(key, value)
            return this
        }
    }
}
