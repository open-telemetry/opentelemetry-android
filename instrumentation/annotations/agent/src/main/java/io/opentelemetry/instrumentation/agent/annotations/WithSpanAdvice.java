/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.agent.annotations;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.instrumentation.library.annotations.WithSpanState;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import net.bytebuddy.asm.Advice;

final class WithSpanAdvice {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Name {}

    @Retention(RetentionPolicy.RUNTIME)
    @interface Kind {}

    @Retention(RetentionPolicy.RUNTIME)
    @interface InheritContext {}

    @Advice.OnMethodEnter(suppress = Throwable.class)
    static WithSpanState enter(
            @Name String name, @Kind SpanKind kind, @InheritContext boolean inheritContext) {
        return WithSpanState.start(name, kind, inheritContext);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
    static void exit(@Advice.Enter WithSpanState state, @Advice.Thrown Throwable error) {
        if (state != null) {
            state.end(error);
        }
    }
}
