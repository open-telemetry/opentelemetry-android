/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.annotations

import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Scope

internal class WithSpanState private constructor(
    private val span: Span,
    private val scope: Scope,
) {
    fun end(error: Throwable?) {
        try {
            scope.close()
            if (error != null) {
                span.recordException(error)
                span.setStatus(StatusCode.ERROR)
            }
        } finally {
            span.end()
        }
    }

    companion object {
        @Volatile
        var tracer: Tracer? = null

        @JvmStatic
        fun start(
            name: String,
            kind: SpanKind,
            inheritContext: Boolean,
        ): WithSpanState? {
            val builder = tracer?.spanBuilder(name)?.setSpanKind(kind) ?: return null
            if (!inheritContext) {
                builder.setNoParent()
            }
            val span = builder.startSpan()
            return WithSpanState(span, span.makeCurrent())
        }
    }
}
