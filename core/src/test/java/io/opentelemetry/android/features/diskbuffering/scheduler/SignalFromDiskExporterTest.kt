/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.features.diskbuffering.scheduler

import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter
import io.opentelemetry.contrib.disk.buffering.storage.SignalStorage
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileSpanStorage
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.metrics.export.MetricExporter
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.sdk.trace.export.SpanExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SignalFromDiskExporterTest {
    @MockK
    private lateinit var spanStorage: SignalStorage.Span

    @MockK
    private lateinit var spanExporter: SpanExporter

    @MockK
    private lateinit var metricStorage: SignalStorage.Metric

    @MockK
    private lateinit var metricExporter: MetricExporter

    @MockK
    private lateinit var logStorage: SignalStorage.LogRecord

    @MockK
    private lateinit var logExporter: LogRecordExporter

    private lateinit var instance: SignalFromDiskExporter

    @BeforeEach
    fun setUp() {
        MockKAnnotations.init(this)
        instance = makeInstance()
    }

    @Test
    fun `export spans successfully`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 2))
        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        assertThat(instance.exportSpansFromDisk()).isTrue()
        verify(exactly = 2) { spanExporter.export(any()) }
    }

    @Test
    fun `export metrics successfully`() {
        every { metricStorage.iterator() }.returns(makeIterator(size = 2))
        every { metricExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        assertThat(instance.exportMetricsFromDisk()).isTrue()
        verify(exactly = 2) { metricExporter.export(any()) }
    }

    @Test
    fun `export logs successfully`() {
        every { logStorage.iterator() }.returns(makeIterator(size = 2))
        every { logExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        assertThat(instance.exportLogsFromDisk()).isTrue()
        verify(exactly = 2) { logExporter.export(any()) }
    }

    @Test
    fun `stop exporting spans on first failure`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 3))
        every { spanExporter.export(any()) }
            .returns(CompletableResultCode.ofSuccess())
            .andThen(CompletableResultCode.ofFailure())
        assertThat(instance.exportSpansFromDisk()).isFalse()
        verify(exactly = 2) { spanExporter.export(any()) }
    }

    @Test
    fun `stop exporting metrics on first failure`() {
        every { metricStorage.iterator() }.returns(makeIterator(size = 3))
        every { metricExporter.export(any()) }
            .returns(CompletableResultCode.ofSuccess())
            .andThen(CompletableResultCode.ofFailure())
        assertThat(instance.exportMetricsFromDisk()).isFalse()
        verify(exactly = 2) { metricExporter.export(any()) }
    }

    @Test
    fun `stop exporting logs on first failure`() {
        every { logStorage.iterator() }.returns(makeIterator(size = 3))
        every { logExporter.export(any()) }
            .returns(CompletableResultCode.ofSuccess())
            .andThen(CompletableResultCode.ofFailure())
        assertThat(instance.exportLogsFromDisk()).isFalse()
        verify(exactly = 2) { logExporter.export(any()) }
    }

    @Test
    fun `Return true when all exports succeed`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 1))
        every { metricStorage.iterator() }.returns(makeIterator(size = 1))
        every { logStorage.iterator() }.returns(makeIterator(size = 1))

        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { metricExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { logExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())

        assertThat(instance.exportAllSignalsFromDisk()).isTrue()
        verify { spanExporter.export(any()) }
        verify { metricExporter.export(any()) }
        verify { logExporter.export(any()) }
    }

    @Test
    fun `Return false when spans export fails`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 1))
        every { metricStorage.iterator() }.returns(makeIterator(size = 1))
        every { logStorage.iterator() }.returns(makeIterator(size = 1))

        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofFailure())
        every { metricExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { logExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())

        assertThat(instance.exportAllSignalsFromDisk()).isFalse()
        verify { spanExporter.export(any()) }
    }

    @Test
    fun `Return false when metrics export fails`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 1))
        every { metricStorage.iterator() }.returns(makeIterator(size = 1))
        every { logStorage.iterator() }.returns(makeIterator(size = 1))

        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { metricExporter.export(any()) }.returns(CompletableResultCode.ofFailure())
        every { logExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())

        assertThat(instance.exportAllSignalsFromDisk()).isFalse()
        verify { spanExporter.export(any()) }
        verify { metricExporter.export(any()) }
    }

    @Test
    fun `Return false when logs export fails`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 1))
        every { metricStorage.iterator() }.returns(makeIterator(size = 1))
        every { logStorage.iterator() }.returns(makeIterator(size = 1))

        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { metricExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())
        every { logExporter.export(any()) }.returns(CompletableResultCode.ofFailure())

        assertThat(instance.exportAllSignalsFromDisk()).isFalse()
        verify { spanExporter.export(any()) }
        verify { metricExporter.export(any()) }
        verify { logExporter.export(any()) }
    }

    @Test
    fun `return true and do nothing when signal components are null`() {
        val emptyInstance = SignalFromDiskExporter(null, null, null, null, null, null)
        assertThat(emptyInstance.exportSpansFromDisk()).isTrue()
        assertThat(emptyInstance.exportMetricsFromDisk()).isTrue()
        assertThat(emptyInstance.exportLogsFromDisk()).isTrue()
        assertThat(emptyInstance.exportAllSignalsFromDisk()).isTrue()
    }

    @Test
    fun `exportAllSignalsFromDisk succeeds when only spans are configured`() {
        every { spanStorage.iterator() }.returns(makeIterator(size = 1))
        every { spanExporter.export(any()) }.returns(CompletableResultCode.ofSuccess())

        val spansOnly = SignalFromDiskExporter(spanStorage, spanExporter, null, null, null, null)
        assertThat(spansOnly.exportAllSignalsFromDisk()).isTrue()
        verify(exactly = 1) { spanExporter.export(any()) }
    }

    @Test
    fun `each signal gets its own batch limit`() {
        every { spanStorage.iterator() } returns makeIterator(3)
        every { metricStorage.iterator() } returns makeIterator(3)
        every { logStorage.iterator() } returns makeIterator(3)
        every { spanExporter.export(any()) } returns CompletableResultCode.ofSuccess()
        every { metricExporter.export(any()) } returns CompletableResultCode.ofSuccess()
        every { logExporter.export(any()) } returns CompletableResultCode.ofSuccess()

        assertThat(instance.exportSignalsFromDisk(2)).isTrue()

        verify(exactly = 2) { spanExporter.export(any()) }
        verify(exactly = 2) { metricExporter.export(any()) }
        verify(exactly = 2) { logExporter.export(any()) }
    }

    @Test
    fun `a failure at the limit still reports failure and allows other signals to export`() {
        every { spanStorage.iterator() } returns makeIterator(2)
        every { metricStorage.iterator() } returns makeIterator(0)
        every { logStorage.iterator() } returns makeIterator(2)
        every { spanExporter.export(any()) } returns CompletableResultCode.ofFailure()
        every { logExporter.export(any()) } returns CompletableResultCode.ofSuccess()

        assertThat(instance.exportSignalsFromDisk(1)).isFalse()

        verify(exactly = 1) { spanExporter.export(any()) }
        verify(exactly = 1) { logExporter.export(any()) }
    }

    @Test
    fun `a timeout does not remove the batch at the limit`() {
        val stored = mutableListOf(listOf(mockk<SpanData>()), listOf(mockk<SpanData>()))
        every { spanStorage.iterator() } returns stored.iterator()
        every { spanExporter.export(any()) } returns CompletableResultCode()
        val reader = SignalFromDiskExporter(spanStorage, spanExporter, null, null, null, null, exportTimeoutInMillis = 0)

        assertThat(reader.exportSignalsFromDisk(1)).isFalse()

        verify(exactly = 1) { spanExporter.export(any()) }
        assertThat(stored).hasSize(2)
    }

    @Test
    fun `limited export leaves only unsent batches on disk after reopening`(
        @TempDir directory: File,
    ) {
        val source = InMemorySpanExporter.create()
        val spans =
            SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(source)).build().use { provider ->
                val tracer = provider.get("test")
                for (name in listOf("first", "second", "third")) {
                    tracer.spanBuilder(name).startSpan().end()
                }
                source.finishedSpanItems
            }
        val destination = InMemorySpanExporter.create()
        FileSpanStorage.create(directory).use { storage ->
            for (span in spans) {
                assertThat(storage.write(listOf(span)).isSuccess).isTrue()
            }
        }
        FileSpanStorage.create(directory).use { storage ->
            val reader = SignalFromDiskExporter(storage, destination, null, null, null, null)
            assertThat(reader.exportSignalsFromDisk(1)).isTrue()
            assertThat(destination.finishedSpanItems.map { it.name }).containsExactly("first")
            assertThat(reader.exportSignalsFromDisk(1)).isTrue()
            assertThat(destination.finishedSpanItems.map { it.name }).containsExactly("first", "second")
        }
        FileSpanStorage.create(directory).use { storage ->
            val reader = SignalFromDiskExporter(storage, destination, null, null, null, null)
            assertThat(reader.exportAllSignalsFromDisk()).isTrue()
            assertThat(destination.finishedSpanItems.map { it.name }).containsExactly("first", "second", "third")
        }
    }

    private inline fun <reified T : Any> makeIterator(size: Int): MutableIterator<List<T>> =
        MutableList(size) { listOf(mockk<T>()) }.iterator()

    private fun makeInstance(): SignalFromDiskExporter =
        SignalFromDiskExporter(
            spanStorage,
            spanExporter,
            logStorage,
            logExporter,
            metricStorage,
            metricExporter,
        )
}
