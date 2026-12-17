/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.applifecycle

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.openTelemetryKotlin
import io.opentelemetry.android.session.PassiveSessionProvider

/**
 * Emits a `device.app.lifecycle` event for the app's starting state and for each change of
 * process visibility.
 */
@AutoService(AndroidInstrumentation::class)
class AppLifecycleInstrumentation : AndroidInstrumentation {
    @Volatile
    private var emitter: AppLifecycleEventEmitter? = null

    /**
     * Whether an activity is started now, for an install after the first activity started. Both
     * must agree: `ProcessLifecycleOwner` still reports started for about 700 ms after the last
     * stop, and the process importance can already be foreground before the first activity starts.
     */
    internal var isProcessVisible: () -> Boolean = {
        val started =
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        started && hasVisibleImportance()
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
        if (emitter != null) return
        val logger =
            openTelemetryRum.openTelemetryKotlin
                .loggerProvider
                .getLogger("io.opentelemetry.$name")
        val newEmitter =
            AppLifecycleEventEmitter(
                logger,
                openTelemetryRum.androidClock,
                if (includeSessionId) openTelemetryRum.sessionProvider as? PassiveSessionProvider else null,
            )
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(newEmitter)
        newEmitter.start(isProcessVisible())
        emitter = newEmitter
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val current = emitter ?: return
        emitter = null
        (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(current)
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
