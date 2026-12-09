/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

/**
 * Defines a relative ordering for [AndroidInstrumentation] installation.
 *
 * Lower values are installed first; instrumentations with the same order preserve their
 * discovery order.
 */
interface Ordered {
    /**
     * Returns the installation order priority for this component.
     *
     * Default is `0`. Negative values install earlier; positive values install later.
     */
    fun order(): Int = 0
}
