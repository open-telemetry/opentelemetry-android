/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

import io.opentelemetry.sdk.common.Clock

internal class SdkClockAdapter(
    private val clock: Clock,
) : AndroidClock {
    override fun now(): Long = clock.now()

    override fun nanoTime(): Long = clock.nanoTime()
}
