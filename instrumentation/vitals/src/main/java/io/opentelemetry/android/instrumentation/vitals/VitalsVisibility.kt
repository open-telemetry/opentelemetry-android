/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import io.opentelemetry.android.internal.services.visiblescreen.activities.DefaultingActivityLifecycleCallbacks

/**
 * ProcessLifecycleOwner replays START when installed in a visible app, but delays STOP and
 * coalesces quick returns. Track started activities as well to discard even briefly hidden windows.
 */
internal class VitalsVisibility(
    private val listener: ApplicationStateListener,
) : DefaultLifecycleObserver,
    DefaultingActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private var missedStarts = false
    private val recheck =
        Runnable {
            started = 1
            show()
        }
    private var started = 0
    private var visible = false

    override fun onStart(owner: LifecycleOwner) {
        // Registration can miss an activity's start. Process START guarantees at least one
        // started activity, but cannot tell us how many were already visible in multi-window mode.
        if (started == 0) {
            missedStarts = true
            started = 1
        }
        show()
    }

    override fun onStop(owner: LifecycleOwner) {
        cancelRecheck()
        missedStarts = false
        started = 0
        hide()
    }

    override fun onActivityStarted(activity: Activity) {
        cancelRecheck()
        started++
        show()
    }

    override fun onActivityStopped(activity: Activity) {
        if (started > 0) started--
        if (started != 0 || activity.isChangingConfigurations) return
        hide()
        if (missedStarts) {
            // Drop the uncertain window immediately. If no process STOP follows AndroidX's
            // 700 ms delay, another activity was already visible when we registered.
            cancelRecheck()
            handler.postDelayed(recheck, 1_000L)
        }
    }

    fun cancelRecheck() {
        if (missedStarts) handler.removeCallbacks(recheck)
    }

    private fun show() {
        if (!visible) listener.onApplicationForegrounded()
        visible = true
    }

    private fun hide() {
        if (visible) listener.onApplicationBackgrounded()
        visible = false
    }
}
