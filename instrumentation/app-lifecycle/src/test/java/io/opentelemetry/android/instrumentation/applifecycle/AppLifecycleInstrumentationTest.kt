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
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkConstructor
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
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class AppLifecycleInstrumentationTest {
    private val app = mockk<Application>(relaxed = true)
    private val rum = mockk<OpenTelemetryRum>()
    private val processOwner = FakeProcessOwner()

    @Volatile private var now = 42L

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
                override fun now(): Long = now

                override fun nanoTime(): Long = 42L
            }
    }

    @AfterEach
    fun cleanup() {
        otelTesting.clearLogRecords()
    }

    @Test
    fun `install emits the starting state and follows activity starts`() {
        val instrumentation = instrumentation(visible = false)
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
        instrumentation(visible = true).install(app, rum)

        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey("android.app.state")),
        ).isEqualTo("foreground")
    }

    @Test
    fun `second install does nothing and uninstall unregisters once`() {
        val instrumentation = instrumentation(visible = false)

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
        instrumentation(visible = false).install(app, rum)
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
        instrumentation(visible = false).install(app, rum)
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
        instrumentation(visible = false)
            .apply {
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
        val instrumentation = instrumentation(visible = false)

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
    fun `an activity that stops during an install off the main thread is a background`() {
        val mainThread = Executors.newSingleThreadExecutor()
        try {
            val activity = mockk<Activity>(relaxed = true)
            val callbacks = slot<ActivityLifecycleCallbacks>()
            every { app.registerActivityLifecycleCallbacks(capture(callbacks)) } returns Unit
            val instrumentation =
                instrumentation(visible = true).apply {
                    runOnMainThread = { mainThread.execute(it) }
                    postToMainThread = { mainThread.execute(it) }
                    isProcessVisible = {
                        // The visible activity stops just after the visibility is read. The stop must
                        // wait for the install to finish, or its time is lost.
                        now = 5_000_000
                        val stop = mainThread.submit { callbacks.captured.onActivityStopped(activity) }
                        try {
                            stop.get(100, TimeUnit.MILLISECONDS)
                        } catch (_: TimeoutException) {
                        }
                        true
                    }
                }

            instrumentation.install(app, rum)
            // The first waits for the install, the second for the stop it queued.
            repeat(2) { mainThread.submit {}.get(5, TimeUnit.SECONDS) }

            now = 705_000_000
            mainThread.submit { processOwner.lifecycle.currentState = Lifecycle.State.CREATED }.get(5, TimeUnit.SECONDS)
            mainThread.submit {}.get(5, TimeUnit.SECONDS)

            assertThat(states()).containsExactly("foreground", "background")
            assertThat(otelTesting.logRecords.last().timestampEpochNanos).isLessThan(10_000_000)
        } finally {
            mainThread.shutdownNow()
        }
    }

    @Test
    fun `an activity that stopped just before install is a background once the process stops`() {
        val callbacks = slot<ActivityLifecycleCallbacks>()
        every { app.registerActivityLifecycleCallbacks(capture(callbacks)) } returns Unit
        instrumentation(visible = true).install(app, rum)
        assertThat(states()).containsExactly("foreground")

        processOwner.lifecycle.currentState = Lifecycle.State.CREATED
        assertThat(states()).containsExactly("foreground", "background")
        assertThat(processOwner.lifecycle.observerCount).isZero()

        val activity = mockk<Activity>(relaxed = true)
        callbacks.captured.onActivityStarted(activity)
        callbacks.captured.onActivityStopped(activity)
        assertThat(states()).containsExactly("foreground", "background", "foreground", "background")
    }

    @Test
    fun `uninstall stops following the process`() {
        val instrumentation = instrumentation(visible = true)
        instrumentation.install(app, rum)
        assertThat(processOwner.lifecycle.observerCount).isEqualTo(1)

        instrumentation.uninstall(app, rum)

        assertThat(processOwner.lifecycle.observerCount).isZero()
        processOwner.lifecycle.currentState = Lifecycle.State.CREATED
        assertThat(states()).containsExactly("foreground")
    }

    @Test
    fun `the process stopping while a missed activity rotates is not a change`() {
        val posted = mutableListOf<() -> Unit>()
        val callbacks = slot<ActivityLifecycleCallbacks>()
        every { app.registerActivityLifecycleCallbacks(capture(callbacks)) } returns Unit
        val rotating = mockk<Activity>(relaxed = true)
        every { rotating.isChangingConfigurations } returns true
        instrumentation(visible = true).apply { postToMainThread = { posted.add(it) } }.install(app, rum)

        // After a long pause, the owner reports its stop as soon as the old activity stops.
        processOwner.lifecycle.currentState = Lifecycle.State.CREATED
        callbacks.captured.onActivityStopped(rotating)
        callbacks.captured.onActivityStarted(mockk<Activity>(relaxed = true))
        posted.forEach { it() }

        assertThat(posted).hasSize(1)
        assertThat(states()).containsExactly("foreground")
    }

    @Test
    fun `an uninstall that runs after a reinstall keeps the new install`() {
        val posted = mutableListOf<() -> Unit>()
        val instrumentation = instrumentation(visible = true)
        instrumentation.install(app, rum)
        instrumentation.runOnMainThread = { posted.add(it) }
        instrumentation.uninstall(app, rum)
        instrumentation.runOnMainThread = { it() }
        instrumentation.install(app, rum)
        posted.forEach { it() }

        assertThat(processOwner.lifecycle.observerCount).isEqualTo(1)
        processOwner.lifecycle.currentState = Lifecycle.State.CREATED
        assertThat(states()).containsExactly("foreground", "foreground", "background")
    }

    @Test
    fun `an uninstall from another thread sends nothing before its cleanup runs`() {
        val callbacks = slot<ActivityLifecycleCallbacks>()
        every { app.registerActivityLifecycleCallbacks(capture(callbacks)) } returns Unit
        val instrumentation = instrumentation(visible = false)
        instrumentation.install(app, rum)
        instrumentation.runOnMainThread = {}
        instrumentation.uninstall(app, rum)

        callbacks.captured.onActivityStarted(mockk<Activity>(relaxed = true))

        assertThat(states()).containsExactly("created")
    }

    @Test
    fun `an uninstall before a posted install runs leaves nothing behind`() {
        val posted = mutableListOf<() -> Unit>()
        val instrumentation =
            instrumentation(visible = false).apply {
                runOnMainThread = { posted.add(it) }
            }

        instrumentation.install(app, rum)
        instrumentation.uninstall(app, rum)
        posted.forEach { it() }

        assertThat(otelTesting.logRecords).isEmpty()
        verify(exactly = 0) { app.registerActivityLifecycleCallbacks(any()) }
    }

    @Test
    fun `the main thread runs an install at once and other threads post it`() {
        val mainLooper = mockk<Looper>()
        mockkStatic(Looper::class, Log::class)
        mockkConstructor(Handler::class)
        try {
            every { Looper.getMainLooper() } returns mainLooper
            every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
            val posted = slot<Runnable>()
            every { anyConstructed<Handler>().post(capture(posted)) } returns true
            val runOnMainThread = AppLifecycleInstrumentation().runOnMainThread
            var runs = 0

            every { Looper.myLooper() } returns mainLooper
            runOnMainThread { runs++ }
            assertThat(runs).isEqualTo(1)
            verify(exactly = 0) { anyConstructed<Handler>().post(any()) }

            every { Looper.myLooper() } returns null
            runOnMainThread { runs++ }
            assertThat(runs).isEqualTo(1)
            posted.captured.run()
            assertThat(runs).isEqualTo(2)

            // Nothing catches a posted failure, so it would crash the app.
            runOnMainThread { error("failed") }
            assertThatCode { posted.captured.run() }.doesNotThrowAnyException()
            verify(exactly = 1) { Log.w(any<String>(), any<String>(), any<IllegalStateException>()) }
        } finally {
            unmockkConstructor(Handler::class)
            unmockkStatic(Looper::class, Log::class)
        }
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

    /** Everything runs at once, as when the caller is the main thread. */
    private fun instrumentation(visible: Boolean) =
        AppLifecycleInstrumentation().apply {
            isProcessVisible = { visible }
            processLifecycle = { processOwner.lifecycle }
            runOnMainThread = { it() }
            postToMainThread = { it() }
        }

    private fun states(): List<String?> = otelTesting.logRecords.map { it.attributes.get(stringKey("android.app.state")) }

    private class FakeProcessOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }
}
