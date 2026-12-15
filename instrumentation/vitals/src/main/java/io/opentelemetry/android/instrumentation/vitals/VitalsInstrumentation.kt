/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.content.Context
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.trace.SpanProcessor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Reads the app's CPU and memory use.
 *
 * The processors from [createSpanProcessor] and [createLogRecordProcessor] stamp the readings on
 * every span and log record. Add both while building the SDK.
 */
class VitalsInstrumentation : AndroidInstrumentation {
    private val executor: Lazy<ExecutorService> =
        lazy {
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "otel-vitals").apply { isDaemon = true }
            }
        }
    private val manager: VitalsManager by lazy { VitalsManager(SystemProcessReader(), executor.value) }

    /** Creates a span processor that stamps the readings on every span as it starts. */
    fun createSpanProcessor(): SpanProcessor = VitalsSpanProcessor(manager)

    /** Creates a log record processor that stamps the readings on every log record. */
    fun createLogRecordProcessor(): LogRecordProcessor = VitalsLogRecordProcessor(manager)

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        // Processors are registered when the SDK is built.
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        if (executor.isInitialized()) executor.value.shutdownNow()
    }

    override val name: String = "vitals"
}
