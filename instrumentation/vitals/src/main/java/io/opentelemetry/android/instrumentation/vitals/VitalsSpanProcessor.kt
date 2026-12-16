/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.opentelemetry.context.Context
import io.opentelemetry.sdk.trace.ReadWriteSpan
import io.opentelemetry.sdk.trace.ReadableSpan
import io.opentelemetry.sdk.trace.SpanProcessor

/** Adds CPU and memory readings to every span as it starts, leaving alone those it carries. */
internal class VitalsSpanProcessor(
    private val manager: VitalsManager,
) : SpanProcessor {
    override fun onStart(
        parentContext: Context,
        span: ReadWriteSpan,
    ) {
        manager.stamp(
            has = { span.getAttribute(it) != null },
            putCpu = span::setAttribute,
            putMemory = span::setAttribute,
        )
    }

    override fun isStartRequired(): Boolean = true

    override fun onEnd(span: ReadableSpan) {
        // nop
    }

    override fun isEndRequired(): Boolean = false
}
