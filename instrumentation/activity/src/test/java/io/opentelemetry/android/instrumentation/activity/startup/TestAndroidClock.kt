/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity.startup

import io.opentelemetry.android.AndroidClock
import java.util.concurrent.TimeUnit

internal object TestAndroidClock : AndroidClock {
    override fun now(): Long = TimeUnit.MILLISECONDS.toNanos(System.currentTimeMillis())

    override fun nanoTime(): Long = System.nanoTime()
}
