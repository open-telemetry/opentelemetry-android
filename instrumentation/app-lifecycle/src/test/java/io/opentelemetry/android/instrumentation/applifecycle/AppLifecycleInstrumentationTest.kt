/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.applifecycle

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.Application
import android.app.Application.ActivityLifecycleCallbacks
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.opentelemetry.android.AndroidClock
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.session.PassiveSessionProvider
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class AppLifecycleInstrumentationTest {
    private val app = mockk<Application>(relaxed = true)
    private val rum = mockk<OpenTelemetryRum>()

    private companion object {
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    @BeforeEach
    fun setup() {
        every { app.applicationContext } returns app
        every { rum.openTelemetry } returns otelTesting.openTelemetry
        every { rum.sessionProvider } returns SessionProvider.getNoop()
        every { rum.androidClock } returns
            object : AndroidClock {
                override fun now(): Long = 42L

                override fun nanoTime(): Long = 42L
            }
    }

    @AfterEach
    fun cleanup() {
        otelTesting.clearLogRecords()
    }

    @Test
    fun `install emits the starting state and follows activity starts`() {
        val instrumentation = AppLifecycleInstrumentation().apply { isProcessVisible = { false } }
        val callbacks = slot<ActivityLifecycleCallbacks>()

        instrumentation.install(app, rum)

        verify(exactly = 1) { app.registerActivityLifecycleCallbacks(capture(callbacks)) }
        callbacks.captured.onActivityStarted(mockk<Activity>(relaxed = true))
        val records = otelTesting.logRecords
        assertThat(records.map { it.attributes.get(stringKey("android.app.state")) })
            .containsExactly("created", "foreground")
        assertThat(records.first().instrumentationScopeInfo.name).isEqualTo("io.opentelemetry.app_lifecycle")
    }

    @Test
    fun `install derives foreground when an activity is already started`() {
        AppLifecycleInstrumentation().apply { isProcessVisible = { true } }.install(app, rum)

        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey("android.app.state")),
        ).isEqualTo("foreground")
    }

    @Test
    fun `second install does nothing and uninstall unregisters once`() {
        val instrumentation = AppLifecycleInstrumentation().apply { isProcessVisible = { false } }

        instrumentation.install(app, rum)
        instrumentation.install(app, rum)
        instrumentation.uninstall(app, rum)
        instrumentation.uninstall(app, rum)

        assertThat(otelTesting.logRecords).hasSize(1)
        verify(exactly = 1) { app.registerActivityLifecycleCallbacks(any()) }
        verify(exactly = 1) { app.unregisterActivityLifecycleCallbacks(any()) }
    }

    @Test
    fun `background reads the session from a passive session provider`() {
        val sessionProvider = mockk<SessionProvider>(moreInterfaces = arrayOf(PassiveSessionProvider::class))
        every { (sessionProvider as PassiveSessionProvider).peekSessionId() } returns "live-session"
        every { rum.sessionProvider } returns sessionProvider
        val activity = mockk<Activity>(relaxed = true)
        val callbacks = slot<ActivityLifecycleCallbacks>()
        AppLifecycleInstrumentation().apply { isProcessVisible = { false } }.install(app, rum)
        verify { app.registerActivityLifecycleCallbacks(capture(callbacks)) }

        callbacks.captured.onActivityStarted(activity)
        callbacks.captured.onActivityStopped(activity)

        val background = otelTesting.logRecords.last()
        assertThat(background.attributes.get(stringKey("android.app.state"))).isEqualTo("background")
        assertThat(background.attributes.get(stringKey("session.id"))).isEqualTo("live-session")
    }

    @Test
    fun `background leaves the session to a provider that can't be read passively`() {
        val sessionProvider = mockk<SessionProvider>()
        every { rum.sessionProvider } returns sessionProvider
        val activity = mockk<Activity>(relaxed = true)
        val callbacks = slot<ActivityLifecycleCallbacks>()
        AppLifecycleInstrumentation().apply { isProcessVisible = { false } }.install(app, rum)
        verify { app.registerActivityLifecycleCallbacks(capture(callbacks)) }

        callbacks.captured.onActivityStarted(activity)
        callbacks.captured.onActivityStopped(activity)

        val background = otelTesting.logRecords.last()
        assertThat(background.attributes.get(stringKey("android.app.state"))).isEqualTo("background")
        assertThat(background.attributes.get(stringKey("session.id"))).isNull()
        verify(exactly = 0) { sessionProvider.getSessionId() }
    }

    @Test
    fun `without session IDs background is sent without one`() {
        val sessionProvider = mockk<SessionProvider>(moreInterfaces = arrayOf(PassiveSessionProvider::class))
        every { (sessionProvider as PassiveSessionProvider).peekSessionId() } returns null
        every { rum.sessionProvider } returns sessionProvider
        val activity = mockk<Activity>(relaxed = true)
        val callbacks = slot<ActivityLifecycleCallbacks>()
        AppLifecycleInstrumentation()
            .apply {
                isProcessVisible = { false }
                includeSessionId = false
            }.install(app, rum)
        verify { app.registerActivityLifecycleCallbacks(capture(callbacks)) }

        callbacks.captured.onActivityStarted(activity)
        callbacks.captured.onActivityStopped(activity)
        every { (sessionProvider as PassiveSessionProvider).peekSessionId() } returns "live-session"
        callbacks.captured.onActivityStarted(activity)
        callbacks.captured.onActivityStopped(activity)

        val records = otelTesting.logRecords
        assertThat(records.map { it.attributes.get(stringKey("android.app.state")) })
            .containsExactly("created", "foreground", "background", "foreground", "background")
        assertThat(records.mapNotNull { it.attributes.get(stringKey("session.id")) }).isEmpty()
        verify(exactly = 0) { (sessionProvider as PassiveSessionProvider).peekSessionId() }
    }

    @Test
    fun `install and uninstall work without an Application context`() {
        val context = mockk<Context>()
        every { context.applicationContext } returns mockk<Context>()
        val instrumentation = AppLifecycleInstrumentation().apply { isProcessVisible = { false } }

        instrumentation.install(context, rum)
        instrumentation.uninstall(context, rum)

        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey("android.app.state")),
        ).isEqualTo("created")
    }

    @Test
    fun `default visibility needs a started activity and a visible process`() {
        val lifecycle = mockk<Lifecycle>()
        val owner = mockk<LifecycleOwner>()
        every { owner.lifecycle } returns lifecycle
        var importance = 0
        var memoryStateFails = false
        mockkObject(ProcessLifecycleOwner.Companion)
        mockkStatic(ActivityManager::class)
        try {
            every { ProcessLifecycleOwner.get() } returns owner
            every { ActivityManager.getMyMemoryState(any()) } answers {
                if (memoryStateFails) throw SecurityException()
                firstArg<RunningAppProcessInfo>().importance = importance
            }
            val isProcessVisible = AppLifecycleInstrumentation().isProcessVisible

            fun visible(
                state: Lifecycle.State,
                processImportance: Int,
                fails: Boolean = false,
            ): Boolean {
                every { lifecycle.currentState } returns state
                importance = processImportance
                memoryStateFails = fails
                return isProcessVisible()
            }

            assertThat(visible(Lifecycle.State.STARTED, RunningAppProcessInfo.IMPORTANCE_FOREGROUND)).isTrue()
            assertThat(visible(Lifecycle.State.RESUMED, RunningAppProcessInfo.IMPORTANCE_VISIBLE)).isTrue()
            assertThat(
                visible(Lifecycle.State.STARTED, RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE),
            ).isFalse()
            assertThat(visible(Lifecycle.State.CREATED, RunningAppProcessInfo.IMPORTANCE_FOREGROUND)).isFalse()
            assertThat(
                visible(Lifecycle.State.STARTED, RunningAppProcessInfo.IMPORTANCE_FOREGROUND, fails = true),
            ).isFalse()
        } finally {
            unmockkStatic(ActivityManager::class)
            unmockkObject(ProcessLifecycleOwner.Companion)
        }
    }
}
