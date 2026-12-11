/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.common.Clock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OpenTelemetryRumTest {
    @Test
    fun `default androidClock delegates to clock`() {
        val rum = LegacyOpenTelemetryRum()

        assertThat(rum.androidClock.now()).isEqualTo(NOW_NANOS)
        assertThat(rum.androidClock.nanoTime()).isEqualTo(NANO_TIME)
    }

    private class LegacyOpenTelemetryRum : OpenTelemetryRum {
        override val openTelemetry: OpenTelemetry = OpenTelemetry.noop()
        override val sessionProvider: SessionProvider = SessionProvider.getNoop()

        @Deprecated("Use androidClock instead.", replaceWith = ReplaceWith("androidClock"))
        override val clock: Clock =
            object : Clock {
                override fun now(): Long = NOW_NANOS

                override fun nanoTime(): Long = NANO_TIME
            }

        override fun emitEvent(
            eventName: String,
            body: String,
            attributes: Attributes,
        ) {
        }

        override fun shutdown() {
        }
    }

    private companion object {
        const val NOW_NANOS = 1_234_567_890_000L
        const val NANO_TIME = 42L
    }
}
