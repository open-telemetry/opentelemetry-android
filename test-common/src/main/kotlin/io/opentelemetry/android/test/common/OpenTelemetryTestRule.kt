/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

/** Captures telemetry from successful JUnit 4 tests when enabled; collection requires an output directory. */
class OpenTelemetryTestRule(
    private val collectTelemetryDocs: Boolean = java.lang.Boolean.getBoolean("collectTelemetryDocs"),
    private val outputDirectory: File? = System.getProperty("otel.telemetryDocs.outputDirectory")?.let(::File),
) : TestRule {
    private val delegate = OpenTelemetryRule.create()

    val openTelemetry: OpenTelemetry
        get() = delegate.openTelemetry

    @ExperimentalApi
    val openTelemetryKotlin: io.opentelemetry.kotlin.OpenTelemetry
        get() = delegate.openTelemetryKotlin

    val logRecords: List<LogRecordData>
        get() = delegate.logRecords

    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        delegate.apply(
            object : Statement() {
                override fun evaluate() {
                    base.evaluate()
                    if (collectTelemetryDocs) {
                        TelemetryObservationWriter.write(
                            requireNotNull(outputDirectory) { "otel.telemetryDocs.outputDirectory is required for telemetry collection" },
                            delegate.spans,
                            delegate.logRecords,
                        )
                    }
                }
            },
            description,
        )
}
