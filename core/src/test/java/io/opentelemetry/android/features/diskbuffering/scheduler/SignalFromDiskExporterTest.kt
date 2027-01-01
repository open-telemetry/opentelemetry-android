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
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileLogRecordStorage
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.metrics.export.MetricExporter
import io.opentelemetry.sdk.testing.logs.TestLogRecordData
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
    fun `retry a failed log batch before reading the next batch from disk`(
        @TempDir dir: File,
    ) {
        withLogBatches(dir, CompletableResultCode.ofFailure()) { reader, attempts ->
            assertThat(reader.exportLogsFromDisk()).isFalse()
            assertThat(attempts).containsExactly("A")
            assertThat(reader.exportLogsFromDisk()).isTrue()
            assertThat(attempts).containsExactly("A", "A", "B")
        }
    }

    @Test
    fun `retry only the failed batch after a successful disk export`(
        @TempDir dir: File,
    ) {
        withLogBatches(dir, CompletableResultCode.ofFailure(), attemptNumber = 2) { reader, attempts ->
            assertThat(reader.exportLogsFromDisk()).isFalse()
            assertThat(attempts).containsExactly("A", "B")
            assertThat(reader.exportLogsFromDisk()).isTrue()
            assertThat(attempts).containsExactly("A", "B", "B")
        }
    }

    @Test
    fun `do not resend a timed out batch that succeeds later`(
        @TempDir dir: File,
    ) {
        val result = CompletableResultCode()
        withLogBatches(dir, result) { reader, attempts ->
            assertThat(reader.exportLogsFromDisk()).isFalse()
            assertThat(reader.exportLogsFromDisk()).isFalse()
            assertThat(attempts).containsExactly("A")

            result.succeed()
            assertThat(reader.exportLogsFromDisk()).isTrue()
            assertThat(attempts).containsExactly("A", "B")
        }
    }

    @Test
    fun `retry a timed out batch when it eventually fails`(
        @TempDir dir: File,
    ) {
        val result = CompletableResultCode()
        withLogBatches(dir, result) { reader, attempts ->
            assertThat(reader.exportLogsFromDisk()).isFalse()
            result.fail()
            assertThat(reader.exportLogsFromDisk()).isTrue()
            assertThat(attempts).containsExactly("A", "A", "B")
        }
    }

    @Test
    fun `a pending span export does not block metrics or logs`() {
        every { spanStorage.iterator() } returns makeIterator(1)
        every { metricStorage.iterator() } returns makeIterator(1)
        every { logStorage.iterator() } returns makeIterator(1)
        every { spanExporter.export(any()) } returns CompletableResultCode()
        every { metricExporter.export(any()) } returns CompletableResultCode.ofSuccess()
        every { logExporter.export(any()) } returns CompletableResultCode.ofSuccess()
        val reader = SignalFromDiskExporter(spanStorage, spanExporter, logStorage, logExporter, metricStorage, metricExporter, 0)

        assertThat(reader.exportAllSignalsFromDisk()).isFalse()
        assertThat(reader.exportAllSignalsFromDisk()).isFalse()
        verify(exactly = 1) { spanExporter.export(any()) }
        verify(exactly = 1) { metricExporter.export(any()) }
        verify(exactly = 1) { logExporter.export(any()) }
    }

    @Test
    fun `a reentrant export cannot advance the same iterator`() {
        every { metricStorage.iterator() } returns makeIterator(2)
        every { metricExporter.export(any()) } answers {
            assertThat(instance.exportMetricsFromDisk()).isFalse()
            CompletableResultCode.ofSuccess()
        }

        assertThat(instance.exportMetricsFromDisk()).isTrue()
        verify(exactly = 2) { metricExporter.export(any()) }
    }

    @Test
    fun `an expired pending batch does not block later batches indefinitely`() {
        every { spanStorage.iterator() } returns makeIterator(2)
        every { spanExporter.export(any()) } returns CompletableResultCode() andThen CompletableResultCode.ofSuccess()
        val reader =
            SignalFromDiskExporter(
                spanStorage,
                spanExporter,
                null,
                null,
                null,
                null,
                exportTimeoutInMillis = 0,
                maxPendingAgeMillis = 0,
            )

        assertThat(reader.exportSpansFromDisk()).isFalse()
        assertThat(reader.exportSpansFromDisk()).isFalse()
        assertThat(reader.exportSpansFromDisk()).isTrue()
        verify(exactly = 2) { spanExporter.export(any()) }
    }

    @Test
    fun `a failed batch remains on disk across repeated attempts and reopening`(
        @TempDir dir: File,
    ) {
        val log = TestLogRecordData.builder().setBody("only").build()
        FileLogRecordStorage.create(dir).use { writer ->
            assertThat(writer.write(listOf(log)).isSuccess).isTrue()
        }
        every { logExporter.export(any()) } returns CompletableResultCode.ofFailure()
        FileLogRecordStorage.create(dir).use { storage ->
            val reader = SignalFromDiskExporter(null, null, storage, logExporter, null, null)
            assertThat(reader.exportLogsFromDisk()).isFalse()
            assertThat(reader.exportLogsFromDisk()).isFalse()
        }
        verify(exactly = 2) { logExporter.export(any()) }
        FileLogRecordStorage.create(dir).use { reopened ->
            val stored = reopened.single().single()
            assertThat(stored.bodyValue!!.asString()).isEqualTo("only")
        }
    }

    private fun withLogBatches(
        dir: File,
        result: CompletableResultCode,
        attemptNumber: Int = 1,
        check: (SignalFromDiskExporter, List<String>) -> Unit,
    ) {
        FileLogRecordStorage.create(dir).use { writer ->
            for (body in listOf("A", "B")) {
                val log = TestLogRecordData.builder().setBody(body).build()
                assertThat(writer.write(listOf(log)).isSuccess).isTrue()
            }
        }
        val attempts = mutableListOf<String>()
        every { logExporter.export(any()) } answers {
            attempts.add(firstArg<Collection<LogRecordData>>().single().bodyValue!!.asString())
            if (attempts.size == attemptNumber) result else CompletableResultCode.ofSuccess()
        }

        FileLogRecordStorage.create(dir).use { storage ->
            val reader = SignalFromDiskExporter(null, null, storage, logExporter, null, null, exportTimeoutInMillis = 0)
            check(reader, attempts)
        }
        FileLogRecordStorage.create(dir).use { reopened ->
            assertThat(reopened.iterator().hasNext()).isFalse()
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
