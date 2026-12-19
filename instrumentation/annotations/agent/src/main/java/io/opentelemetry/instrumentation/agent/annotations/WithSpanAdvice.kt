/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.opentelemetry.instrumentation.agent.annotations

import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.instrumentation.library.annotations.WithSpanState
import net.bytebuddy.asm.Advice

internal object WithSpanAdvice {
    annotation class Name

    annotation class Kind

    annotation class InheritContext

    @JvmStatic
    @Advice.OnMethodEnter(suppress = Throwable::class)
    fun enter(
        @Name name: String,
        @Kind kind: SpanKind,
        @InheritContext inheritContext: Boolean,
    ): WithSpanState? = WithSpanState.start(name, kind, inheritContext)

    @JvmStatic
    @Advice.OnMethodExit(onThrowable = Throwable::class, suppress = Throwable::class)
    fun exit(
        @Advice.Enter state: WithSpanState?,
        @Advice.Thrown error: Throwable?,
    ) {
        state?.end(error)
    }
}
