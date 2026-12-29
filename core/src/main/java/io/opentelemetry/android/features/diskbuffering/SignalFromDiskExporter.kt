/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.features.diskbuffering

import androidx.annotation.WorkerThread
import io.opentelemetry.contrib.disk.buffering.storage.SignalStorage
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.metrics.export.MetricExporter
import io.opentelemetry.sdk.trace.export.SpanExporter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Entrypoint to read and export previously cached signals.
 */
class SignalFromDiskExporter
    @JvmOverloads
    internal constructor(
        spanStorage: SignalStorage.Span?,
        spanExporter: SpanExporter?,
        logStorage: SignalStorage.LogRecord?,
        logExporter: LogRecordExporter?,
        metricStorage: SignalStorage.Metric?,
        metricExporter: MetricExporter?,
        private val exportTimeoutInMillis: Long = TimeUnit.SECONDS.toMillis(5),
    ) {
        private val spanReader =
            if (spanStorage != null && spanExporter != null) BatchReader(spanStorage, spanExporter::export) else null
        private val metricReader =
            if (metricStorage != null && metricExporter != null) BatchReader(metricStorage, metricExporter::export) else null
        private val logReader =
            if (logStorage != null && logExporter != null) BatchReader(logStorage, logExporter::export) else null

        /**
         * Exports all persisted spans from the disk and deletes the successfully consumed batches
         * from the disk. It aborts the exporting on the first failure.
         *
         * @return `true`, if the exporting completely succeeded, `false` otherwise.
         */
        @WorkerThread
        fun exportSpansFromDisk(): Boolean = spanReader?.export() ?: true

        /**
         * Exports all persisted metrics from the disk and deletes the successfully consumed batches
         * from the disk. It aborts the exporting on the first failure.
         *
         * @return `true`, if the exporting completely succeeded, `false` otherwise.
         */
        @WorkerThread
        fun exportMetricsFromDisk(): Boolean = metricReader?.export() ?: true

        /**
         * Exports all persisted logs from the disk and deletes the successfully consumed batches
         * from the disk. It aborts the exporting on the first failure.
         *
         * @return `true`, if the exporting completely succeeded, `false` otherwise.
         */
        @WorkerThread
        fun exportLogsFromDisk(): Boolean = logReader?.export() ?: true

        private inner class BatchReader<T>(
            private val storage: SignalStorage<T>,
            private val exporter: (MutableCollection<T>) -> CompletableResultCode,
        ) {
            private val exporting = AtomicBoolean()
            private var pending: MutableCollection<T>? = null
            private var lastAttempt: CompletableResultCode? = null

            fun export(): Boolean {
                if (!exporting.compareAndSet(false, true)) return false
                try {
                    val batches = storage.iterator()
                    // Even hasNext() deletes the last batch returned by file storage.
                    while (pending != null || batches.hasNext()) {
                        val batch = pending ?: batches.next().also { pending = it }
                        val previous = lastAttempt
                        if (previous != null && !previous.isDone) return false
                        if (previous == null || !previous.isSuccess) {
                            val result = exporter(batch)
                            lastAttempt = result
                            if (!result.join(exportTimeoutInMillis, TimeUnit.MILLISECONDS).isSuccess) return false
                        }
                        pending = null
                        lastAttempt = null
                    }
                    return true
                } finally {
                    exporting.set(false)
                }
            }
        }

        /**
         * Convenience method that attempts to export all kinds of signals from disk.
         *
         * @return `true`, if all exporting completed successfully, `false` otherwise.`
         */
        @WorkerThread
        fun exportAllSignalsFromDisk(): Boolean {
            val successSpans = exportSpansFromDisk()
            val successMetrics = exportMetricsFromDisk()
            val successLogs = exportLogsFromDisk()
            return successSpans && successMetrics && successLogs
        }

        companion object {
            private var instance: SignalFromDiskExporter? = null

            @JvmStatic
            fun get(): SignalFromDiskExporter? = instance

            @JvmStatic
            fun set(signalFromDiskExporter: SignalFromDiskExporter) {
                check(instance == null) { "An instance is already set. You can only set it once." }
                instance = signalFromDiskExporter
            }

            @JvmStatic
            fun resetForTesting() {
                instance = null
            }
        }
    }
