/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.applifecycle

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.opentelemetry.android.AndroidClock
import io.opentelemetry.android.session.PassiveSessionProvider
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.semconv.AndroidAttributes.AndroidAppStateValues
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.kotlin.semconv.events.DeviceAppLifecycleEvent
import java.util.Collections
import java.util.WeakHashMap

/**
 * Emits `device.app.lifecycle` with `android.app.state` from the activities this process has
 * started: `foreground` when the first one starts, `background` when the last one stops.
 *
 * It counts activities itself rather than using `ProcessLifecycleOwner`, which delays the stop by
 * about 700 ms and drops a stop and restart within that delay, so a quick trip away and back would
 * send nothing. A stop whose activity is changing configurations (rotation) still removes it from
 * the count, so the next real stop reaches zero, but sends no `background`; the replacement's start
 * repeats `foreground`, which sends nothing.
 *
 * Each event is at least 1 ms after the previous one, so events that happen in the same
 * millisecond keep their order.
 *
 * Only the starting state (`created` or `foreground`) and `foreground` may start a session.
 * `background` is passive: with a [PassiveSessionProvider] it carries the current session's ID, or
 * is dropped when there is no live session.
 */
@OptIn(IncubatingApi::class)
internal class AppLifecycleEventEmitter(
    private val logger: Logger,
    private val clock: AndroidClock,
    private val passiveSessionProvider: PassiveSessionProvider?,
) : Application.ActivityLifecycleCallbacks {
    private val lock = Any()

    // Weak keys: an activity that never reports its stop (process teardown) is not leaked.
    private val started: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap())

    // An activity that was already started when the emitter started, so its start was missed. It
    // stays counted until a stop the emitter did not see the start of, whatever starts meanwhile.
    private var untrackedStarted = 0
    private var isStarted = false
    private var lastState: AndroidAppStateValues? = null
    private var lastTimestampNanos: Long? = null

    private val isVisible: Boolean
        get() = started.isNotEmpty() || untrackedStarted > 0

    /**
     * Emits the starting state: `foreground` if an activity is started now ([visible], or one this
     * emitter has seen start), otherwise `created`. `created` relies on the documented install point,
     * `OpenTelemetryRumInitializer` in `Application.onCreate`, before any activity can start.
     */
    fun start(visible: Boolean) {
        synchronized(lock) {
            if (isStarted) return
            isStarted = true
            if (visible && started.isEmpty()) untrackedStarted = 1
            // The process's first session counts as current, so the starting state may create it.
            emitLocked(if (isVisible) AndroidAppStateValues.FOREGROUND else AndroidAppStateValues.CREATED)
        }
    }

    override fun onActivityStarted(activity: Activity) {
        synchronized(lock) {
            started.add(activity)
            if (isStarted) emitLocked(AndroidAppStateValues.FOREGROUND)
        }
    }

    override fun onActivityStopped(activity: Activity) {
        synchronized(lock) {
            if (!started.remove(activity) && untrackedStarted > 0) untrackedStarted--
            // The replacement starts right after a configuration change: the app never left. The
            // count has already dropped, and the replacement's start repeats `foreground`.
            if (!isStarted || isVisible || activity.isChangingConfigurations) return
            emitLocked(AndroidAppStateValues.BACKGROUND)
        }
    }

    private fun emitLocked(state: AndroidAppStateValues) {
        if (state == lastState) return
        lastState = state
        val sessionId =
            if (state == AndroidAppStateValues.BACKGROUND && passiveSessionProvider != null) {
                // No live session: drop the record rather than let it start one.
                passiveSessionProvider.peekSessionId() ?: return
            } else {
                null
            }
        val timestamp = nextTimestampLocked()
        DeviceAppLifecycleEvent(androidAppState = state.value).emit(logger, timestamp = timestamp) {
            sessionId?.let { setStringAttribute(SESSION_ID, it) }
        }
    }

    private fun nextTimestampLocked(): Long {
        val now = clock.now()
        val previous = lastTimestampNanos
        val timestamp = if (previous != null && now < previous + MIN_STEP_NANOS) previous + MIN_STEP_NANOS else now
        lastTimestampNanos = timestamp
        return timestamp
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit

    private companion object {
        const val MIN_STEP_NANOS = 1_000_000L
    }
}
