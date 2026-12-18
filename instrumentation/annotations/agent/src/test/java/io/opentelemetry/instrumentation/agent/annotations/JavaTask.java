/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.agent.annotations;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import java.util.concurrent.Callable;

public class JavaTask implements Callable<String> {
    @Override
    @WithSpan(inheritContext = false)
    public String call() {
        return Span.current().getSpanContext().getSpanId();
    }
}
