/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.applifecycle

import android.app.Activity
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.AndroidClock
import io.opentelemetry.android.session.PassiveSessionProvider
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.toOtelKotlinApi
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class AppLifecycleEventEmitterTest {
    private lateinit var logger: Logger
    private val clock = FakeClock()
    private val activity = mockk<Activity>(relaxed = true)

    private companion object {
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()

        val APP_STATE = stringKey("android.app.state")
        val SESSION_ID = stringKey("session.id")
    }

    @BeforeEach
    fun setup() {
        logger =
            otelTesting.openTelemetry
                .toOtelKotlinApi()
                .loggerProvider
                .getLogger("testLogger")
    }

    @AfterEach
    fun cleanup() {
        otelTesting.clearLogRecords()
    }

    @Test
    fun `starts created when no activity has been visible`() {
        emitter().start(visible = false)

        assertThat(states()).containsExactly("created")
    }

    @Test
    fun `starts foreground when an activity is already started`() {
        emitter().start(visible = true)

        assertThat(states()).containsExactly("foreground")
    }

    @Test
    fun `emits one event per change with only the state attribute and no body`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("created", "foreground", "background", "foreground")
        otelTesting.logRecords.forEach {
            assertThat(it.eventName).isEqualTo("device.app.lifecycle")
            assertThat(it.attributes.asMap()).containsOnlyKeys(APP_STATE)
            assertThat(it.bodyValue).isNull()
        }
    }

    @Test
    fun `a quick trip away and back is a background and a foreground`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        clock.now = 10_000_000
        emitter.onActivityStopped(activity)
        clock.now = 300_000_000
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("created", "foreground", "background", "foreground")
    }

    @Test
    fun `a second activity stopping while another is started is not a change`() {
        val emitter = emitter()
        val other = mockk<Activity>(relaxed = true)
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStarted(other)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("created", "foreground")
    }

    @Test
    fun `a rotation is not a change`() {
        val emitter = emitter()
        val rotating = mockk<Activity>(relaxed = true)
        every { rotating.isChangingConfigurations } returns true
        emitter.start(visible = false)
        emitter.onActivityStarted(rotating)
        emitter.onActivityStopped(rotating)
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("created", "foreground")
    }

    @Test
    fun `a rotation, then home, is a background`() {
        val emitter = emitter()
        val rotating = mockk<Activity>(relaxed = true)
        every { rotating.isChangingConfigurations } returns true
        emitter.start(visible = false)
        emitter.onActivityStarted(rotating)
        emitter.onActivityStopped(rotating)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("created", "foreground", "background")
    }

    @Test
    fun `the last activity stopping after a late start is a background once the process stops`() {
        val emitter = emitter()
        emitter.start(visible = true)
        clock.now = 5_000_000
        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground")

        clock.now = 705_000_000
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground", "background")
        // Dated when the activity stopped, not when the process was reported stopped.
        assertThat(otelTesting.logRecords.last().timestampEpochNanos).isEqualTo(5_000_000)
    }

    @Test
    fun `one of two missed activities stopping is not a background`() {
        val emitter = emitter()
        val other = mockk<Activity>(relaxed = true)
        emitter.start(visible = true)
        // A translucent activity over another one: both were started before install.
        emitter.onActivityStopped(other)
        assertThat(states()).containsExactly("foreground")

        clock.now = 5_000_000
        emitter.onActivityStopped(activity)
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground", "background")
        assertThat(otelTesting.logRecords.last().timestampEpochNanos).isEqualTo(5_000_000)
    }

    @Test
    fun `rotating a missed activity is not a change`() {
        val emitter = emitter()
        val rotating = mockk<Activity>(relaxed = true)
        every { rotating.isChangingConfigurations } returns true
        emitter.start(visible = true)
        emitter.onActivityStopped(rotating)
        emitter.onActivityStarted(activity)
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground")

        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `a missed activity stays counted while another starts and stops`() {
        val emitter = emitter()
        val other = mockk<Activity>(relaxed = true)
        emitter.start(visible = true)
        // A translucent activity opens and closes over the one that was started before install.
        emitter.onActivityStarted(other)
        emitter.onActivityStopped(other)

        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground")
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `navigating away from a missed activity is not a change`() {
        val emitter = emitter()
        val other = mockk<Activity>(relaxed = true)
        emitter.start(visible = true)
        emitter.onActivityStarted(other)
        emitter.onActivityStopped(activity)

        emitter.onActivityStopped(other)
        assertThat(states()).containsExactly("foreground")
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `a stop it never saw start does not end a started activity`() {
        val emitter = emitter()
        val unknown = mockk<Activity>(relaxed = true)
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(unknown)

        assertThat(states()).containsExactly("created", "foreground")
        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("created", "foreground", "background")
    }

    @Test
    fun `an activity seen before start is not counted twice`() {
        val emitter = emitter()
        emitter.onActivityStarted(activity)
        emitter.start(visible = true)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `a missed activity that already stopped is a background once the process stops`() {
        val emitter = emitter()
        emitter.start(visible = true)
        emitter.onProcessStopped()
        emitter.onProcessStopped()

        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `a missed activity that already stopped no longer counts after a quick return`() {
        val emitter = emitter()
        emitter.start(visible = true)
        // The user comes back, then leaves, before the process is reported stopped.
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground")

        emitter.onProcessStopped()
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground", "background", "foreground", "background")
    }

    @Test
    fun `the process stopping keeps an activity the emitter saw start`() {
        val emitter = emitter()
        emitter.start(visible = true)
        emitter.onActivityStarted(activity)
        emitter.onProcessStopped()
        assertThat(states()).containsExactly("foreground")

        emitter.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground", "background")
    }

    @Test
    fun `callbacks before start send nothing`() {
        val emitter = emitter()
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)

        assertThat(states()).isEmpty()
        emitter.start(visible = false)
        assertThat(states()).containsExactly("created")
    }

    @Test
    fun `nothing is sent after stop`() {
        val emitter = emitter()
        emitter.start(visible = true)
        emitter.stop()
        emitter.onActivityStopped(activity)
        emitter.onProcessStopped()
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("foreground")
    }

    @Test
    fun `a start after stop sends nothing`() {
        val emitter = emitter()
        emitter.stop()
        emitter.start(visible = false)

        assertThat(states()).isEmpty()
    }

    @Test
    fun `an activity whose start was missed is a foreground when it resumes`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.onActivityResumed(activity)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("created", "foreground", "background")
    }

    @Test
    fun `resuming a started activity is not a change`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityResumed(activity)
        emitter.onActivityPaused(activity)
        emitter.onActivityResumed(activity)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("created", "foreground", "background")
    }

    @Test
    fun `other activity callbacks send nothing`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.onActivityCreated(activity, null)
        emitter.onActivityPaused(activity)
        emitter.onActivitySaveInstanceState(activity, mockk(relaxed = true))
        emitter.onActivityDestroyed(activity)

        assertThat(states()).containsExactly("created")
    }

    @Test
    fun `repeated callbacks send nothing`() {
        val emitter = emitter()
        emitter.start(visible = false)
        emitter.start(visible = true)
        emitter.onActivityStarted(activity)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        emitter.onActivityStopped(activity)

        assertThat(states()).containsExactly("created", "foreground", "background")
    }

    @Test
    fun `each event is dated when observed`() {
        val emitter = emitter()
        emitter.start(visible = false)
        clock.now = 5_000_000
        emitter.onActivityStarted(activity)
        clock.now = 9_000_000
        emitter.onActivityStopped(activity)

        assertThat(otelTesting.logRecords.map { it.timestampEpochNanos }).containsExactly(1, 5_000_000, 9_000_000)
    }

    @Test
    fun `changes in the same millisecond are 1 ms apart`() {
        val emitter = emitter()
        clock.now = 7_000_000
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        clock.now = 8_500_000
        emitter.onActivityStarted(activity)

        assertThat(otelTesting.logRecords.map { it.timestampEpochNanos })
            .containsExactly(7_000_000, 8_000_000, 9_000_000, 10_000_000)
    }

    @Test
    fun `background keeps the live session without asking for a new one`() {
        val sessions = mockk<PassiveSessionProvider>()
        every { sessions.peekSessionId() } returns "live"
        val emitter = emitter(sessions)
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)

        val background = otelTesting.logRecords.last()
        assertThat(background.attributes.get(APP_STATE)).isEqualTo("background")
        assertThat(background.attributes.get(SESSION_ID)).isEqualTo("live")
    }

    @Test
    fun `background is dropped when the session has expired`() {
        val sessions = mockk<PassiveSessionProvider>()
        every { sessions.peekSessionId() } returns null
        val emitter = emitter(sessions)
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)
        emitter.onActivityStopped(activity)
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("created", "foreground", "foreground")
    }

    @Test
    fun `starting state and foreground do not peek, so they may start a session`() {
        val sessions = mockk<PassiveSessionProvider>()
        val emitter = emitter(sessions)
        emitter.start(visible = false)
        emitter.onActivityStarted(activity)

        assertThat(states()).containsExactly("created", "foreground")
        otelTesting.logRecords.forEach { assertThat(it.attributes.get(SESSION_ID)).isNull() }
        verify(exactly = 0) { sessions.peekSessionId() }
    }

    private fun emitter(sessions: PassiveSessionProvider? = null) = AppLifecycleEventEmitter(logger, clock, sessions)

    private fun states(): List<String?> = otelTesting.logRecords.map { it.attributes.get(APP_STATE) }

    private class FakeClock : AndroidClock {
        var now = 1L

        override fun now(): Long = now

        override fun nanoTime(): Long = now
    }
}
