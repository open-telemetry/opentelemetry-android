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
    private val recheck = Runnable { show() }
    private val started = mutableSetOf<Activity>()
    private var visible = false

    override fun onStart(owner: LifecycleOwner) {
        // A replayed START can mean several visible activities or a pending process STOP.
        // Count only starts we actually observed so a quick reopen cannot leave a phantom activity.
        missedStarts = started.isEmpty()
        show()
    }

    override fun onStop(owner: LifecycleOwner) {
        cancelRecheck()
        missedStarts = false
        started.clear()
        hide()
    }

    override fun onActivityStarted(activity: Activity) {
        cancelRecheck()
        started.add(activity)
        show()
    }

    override fun onActivityStopped(activity: Activity) {
        started.remove(activity)
        if (started.isNotEmpty() || activity.isChangingConfigurations) return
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
