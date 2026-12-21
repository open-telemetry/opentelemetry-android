/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.annotations.testing

import io.opentelemetry.api.trace.Span
import io.opentelemetry.instrumentation.annotations.WithSpan

class AnnotatedTask {
    @WithSpan
    fun currentSpanId(): String = Span.current().spanContext.spanId
}
