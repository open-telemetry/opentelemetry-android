/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.annotations.testing

import io.opentelemetry.android.test.common.OpenTelemetryRumRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test

class InstrumentationTest {
    @Rule
    @JvmField
    val otelRule = OpenTelemetryRumRule()

    @Test
    fun annotatedMethodRunsWithItsSpanCurrent() {
        val id = AnnotatedTask().currentSpanId()
        val span = otelRule.inMemorySpanExporter.finishedSpanItems.single { it.name == "AnnotatedTask.currentSpanId" }
        assertThat(span.spanId).isEqualTo(id)
    }
}
