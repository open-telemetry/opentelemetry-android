/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

/**
 * A source of time used by OpenTelemetry Android.
 */
interface AndroidClock {
    /**
     * Returns the current epoch timestamp in nanoseconds.
     */
    fun now(): Long

    /**
     * Returns a monotonic time source in nanoseconds. This is only meaningful for measuring
     * elapsed time and is not related to wall-clock time.
     */
    fun nanoTime(): Long
}
