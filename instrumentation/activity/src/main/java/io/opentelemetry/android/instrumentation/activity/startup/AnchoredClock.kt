/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity.startup

import io.opentelemetry.android.AndroidClock

internal class AnchoredClock(
    private val clock: AndroidClock,
    private val epochNanos: Long = clock.now(),
    private val nanoTime: Long = clock.nanoTime(),
) {
    fun now(): Long {
        val deltaNanos = clock.nanoTime() - nanoTime
        return epochNanos + deltaNanos
    }
}
