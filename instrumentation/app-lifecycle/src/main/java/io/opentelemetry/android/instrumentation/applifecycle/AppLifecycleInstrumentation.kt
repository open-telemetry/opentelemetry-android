/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.applifecycle

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.openTelemetryKotlin
import io.opentelemetry.android.session.PassiveSessionProvider
import java.util.concurrent.atomic.AtomicReference

/**
 * Emits a `device.app.lifecycle` event for the app's starting state and for each change of
 * process visibility.
 */
@AutoService(AndroidInstrumentation::class)
class AppLifecycleInstrumentation : AndroidInstrumentation {
    private val installation = AtomicReference<Installation?>()

    /**
     * Whether an activity is started now, for an install after the first activity started. Both
     * must agree: `ProcessLifecycleOwner` can still report started for up to about 700 ms after
     * the last stop, and the process importance can already be foreground before the first activity starts.
     */
    internal var isProcessVisible: () -> Boolean = {
        processLifecycle().currentState.isAtLeast(Lifecycle.State.STARTED) && hasVisibleImportance()
    }

    internal var processLifecycle: () -> Lifecycle = { ProcessLifecycleOwner.get().lifecycle }

    /** Runs its argument now on the main thread, or posts it there from another thread. */
    internal var runOnMainThread: (() -> Unit) -> Unit = { action ->
        if (Looper.myLooper() == Looper.getMainLooper()) action() else postToMainThread(action)
    }

    /** A failure is logged, as the one that installs instrumentations does when it calls directly. */
    internal var postToMainThread: (() -> Unit) -> Unit = { action ->
        Handler(Looper.getMainLooper()).post {
            try {
                action()
            } catch (e: Exception) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to follow the app lifecycle", e)
            }
        }
    }

    /**
     * Whether `background` carries the current session's `session.id`, and is dropped when there is
     * no live session. The android agent sets this from its `includeSessionId` session setting. When
     * false, `background` is always sent, without a `session.id`. Set it before install.
     *
     * Reading the session needs a session provider that also implements [PassiveSessionProvider], as
     * the agent's does. With any other provider, `background` is sent without a `session.id`, and the
     * session appender then sets one from [io.opentelemetry.android.session.SessionProvider.getSessionId],
     * which may start or rotate a session.
     */
    var includeSessionId: Boolean = true

    override val name: String = "app_lifecycle"

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        if (installation.get() != null) return
        val logger =
            openTelemetryRum.openTelemetryKotlin
                .loggerProvider
                .getLogger("io.opentelemetry.$name")
        val emitter =
            AppLifecycleEventEmitter(
                logger,
                openTelemetryRum.androidClock,
                if (includeSessionId) openTelemetryRum.sessionProvider as? PassiveSessionProvider else null,
            )
        val new = Installation(emitter)
        if (!installation.compareAndSet(null, new)) return
        // Activity callbacks arrive on the main thread. In one step there, no activity can start or
        // stop between registering, reading the visibility and starting, which would be miscounted.
        runOnMainThread {
            // Uninstalled before this ran.
            if (installation.get() !== new) return@runOnMainThread
            (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(emitter)
            val visible = isProcessVisible()
            emitter.start(visible)
            if (visible) processLifecycle().addObserver(new)
        }
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val current = installation.getAndSet(null) ?: return
        current.emitter.stop()
        // On the main thread too, so it can't overtake an install that is running.
        runOnMainThread {
            (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(current.emitter)
            processLifecycle().removeObserver(current)
        }
    }

    /**
     * After an install while visible, tells the emitter when `ProcessLifecycleOwner` first stops. No
     * activity is started then, so from there on the emitter has seen the start of every started one.
     */
    private inner class Installation(
        val emitter: AppLifecycleEventEmitter,
    ) : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            owner.lifecycle.removeObserver(this)
            // On a configuration change this can run between the old activity's stop and the
            // replacement's start, which are one step on the main thread. Posted, it runs after both.
            postToMainThread(emitter::onProcessStopped)
        }
    }

    private companion object {
        fun hasVisibleImportance(): Boolean {
            val info = RunningAppProcessInfo()
            return try {
                ActivityManager.getMyMemoryState(info)
                // Not a foreground service: that runs without a started activity.
                info.importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND ||
                    info.importance == RunningAppProcessInfo.IMPORTANCE_VISIBLE
            } catch (e: RuntimeException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Couldn't read the process importance; treating it as not visible", e)
                false
            }
        }
    }
}
