/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import io.opentelemetry.sdk.trace.data.SpanData
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import java.io.File

/** Captures telemetry from successful JUnit 5 tests when enabled; collection requires an output directory. */
class OpenTelemetryTestExtension(
    private val collectTelemetryDocs: Boolean = java.lang.Boolean.getBoolean("collectTelemetryDocs"),
    private val outputDirectory: File? = System.getProperty("otel.telemetryDocs.outputDirectory")?.let(::File),
) : BeforeAllCallback,
    BeforeEachCallback,
    AfterEachCallback,
    AfterAllCallback {
    private val delegate = OpenTelemetryExtension.create()

    val openTelemetry: OpenTelemetry
        get() = delegate.openTelemetry

    val spans: List<SpanData>
        get() = delegate.spans

    val logRecords: List<LogRecordData>
        get() = delegate.logRecords

    fun clearSpans() = delegate.clearSpans()

    fun clearLogRecords() = delegate.clearLogRecords()

    override fun beforeAll(context: ExtensionContext) = delegate.beforeAll(context)

    override fun beforeEach(context: ExtensionContext) = delegate.beforeEach(context)

    override fun afterEach(context: ExtensionContext) {
        try {
            if (collectTelemetryDocs && context.executionException.isEmpty) {
                TelemetryObservationWriter.write(
                    requireNotNull(outputDirectory) { "otel.telemetryDocs.outputDirectory is required for telemetry collection" },
                    spans,
                    logRecords,
                )
            }
        } finally {
            delegate.beforeEach(context)
        }
    }

    override fun afterAll(context: ExtensionContext) = delegate.afterAll(context)

    companion object {
        @JvmStatic
        fun create(): OpenTelemetryTestExtension = OpenTelemetryTestExtension()
    }
}
