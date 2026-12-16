/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_AVAILABLE_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_COUNT_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_USED_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_UTILIZATION_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.android.semconv.events.AppVitalsEvent.Companion.APP_VITALS_EVENT_NAME
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.Executor

class VitalsProcessorsTest {
    private val reader = FakeProcessReader()
    private val manager = VitalsManager(reader, Executor { it.run() }) { false }

    init {
        reader.advance(millis = 1000, busyMillis = 400)
    }

    @Test
    fun `stamps spans as they start`() {
        val exporter = InMemorySpanExporter.create()
        val tracer =
            SdkTracerProvider
                .builder()
                .addSpanProcessor(VitalsSpanProcessor(manager))
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build()
                .get("test")

        tracer.spanBuilder("plain").startSpan().end()
        tracer
            .spanBuilder("preset")
            .setAttribute(PROCESS_CPU_USED_TIME_KEY, 9.0)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 1L)
            .startSpan()
            .end()

        tracer
            .spanBuilder("cpu only")
            .setAttribute(PROCESS_CPU_AVAILABLE_TIME_KEY, 3.0)
            .startSpan()
            .end()

        val (plain, preset, cpuOnly) = exporter.finishedSpanItems
        assertThat(plain.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(plain.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isEqualTo(0.4)
        assertThat(plain.attributes.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isEqualTo(4.0)
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(plain.attributes.get(PROCESS_CPU_COUNT_KEY)).isNull()
        // A CPU attribute already there keeps the whole group off; memory is left alone.
        assertThat(preset.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(preset.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isEqualTo(9.0)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(1L)
        assertThat(cpuOnly.attributes.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isEqualTo(3.0)
        assertThat(cpuOnly.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isNull()
        assertThat(cpuOnly.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
    }

    @Test
    fun `only stamps crashes from the current process`() {
        val exporter = InMemoryLogRecordExporter.create()
        val provider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(VitalsLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()

        val recovery = provider.get("io.opentelemetry.native-crash")
        recovery
            .logRecordBuilder()
            .setEventName("app.crash")
            .setTimestamp(Instant.now().minusSeconds(10))
            .emit()
        recovery
            .logRecordBuilder()
            .setEventName("device.crash")
            .setTimestamp(Instant.now())
            .emit()
        provider
            .get("io.opentelemetry.crash")
            .logRecordBuilder()
            .setEventName("app.crash")
            .emit()

        val (replayed, legacy, live) = exporter.finishedLogRecordItems
        assertThat(replayed.attributes.isEmpty).isTrue()
        assertThat(legacy.attributes.isEmpty).isTrue()
        assertThat(live.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(live.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
    }

    @Test
    fun `stamps log records and preserves existing readings`() {
        val exporter = InMemoryLogRecordExporter.create()
        val logger =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(VitalsLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()
                .get(VITALS_SCOPE)

        logger.logRecordBuilder().setBody("plain").emit()
        logger
            .logRecordBuilder()
            .setAttribute(PROCESS_CPU_UTILIZATION_KEY, 0.6)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 5L)
            .emit()

        logger.logRecordBuilder().setAttribute(PROCESS_MEMORY_USAGE_KEY, 7L).emit()

        val (plain, preset, memoryOnly) = exporter.finishedLogRecordItems
        assertThat(plain.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(preset.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.6)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(5L)
        assertThat(memoryOnly.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(7L)
        assertThat(memoryOnly.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
    }

    @Test
    fun `skips app vitals only from the periodic instrumentation`() {
        val exporter = InMemoryLogRecordExporter.create()
        val provider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(VitalsLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()

        provider
            .get(VITALS_SCOPE)
            .logRecordBuilder()
            .setEventName(APP_VITALS_EVENT_NAME)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 5L)
            .emit()

        provider
            .get("app")
            .logRecordBuilder()
            .setEventName(APP_VITALS_EVENT_NAME)
            .emit()

        val (vitals, appEvent) = exporter.finishedLogRecordItems
        assertThat(appEvent.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(vitals.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(vitals.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(5L)
    }

    @Test
    fun `omits readings that are missing`() {
        reader.cpuTime = null
        reader.rss = null
        val manager = VitalsManager(reader, Executor { it.run() }) { false }
        reader.advance(millis = 1000)
        val exporter = InMemorySpanExporter.create()
        SdkTracerProvider
            .builder()
            .addSpanProcessor(VitalsSpanProcessor(manager))
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
            .get("test")
            .spanBuilder("span")
            .startSpan()
            .end()

        assertThat(
            exporter.finishedSpanItems
                .single()
                .attributes.isEmpty,
        ).isTrue()
    }
}
