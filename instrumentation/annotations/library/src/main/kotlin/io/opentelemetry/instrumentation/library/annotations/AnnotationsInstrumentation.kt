/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.annotations

import android.content.Context
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation

@AutoService(AndroidInstrumentation::class)
internal class AnnotationsInstrumentation : AndroidInstrumentation {
    override val name: String = "annotations"

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        WithSpanState.tracer = openTelemetryRum.openTelemetry.getTracer("io.opentelemetry.android.annotations")
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        WithSpanState.tracer = null
    }
}
