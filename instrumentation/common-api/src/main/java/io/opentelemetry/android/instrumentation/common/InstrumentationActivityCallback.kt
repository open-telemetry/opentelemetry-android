/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.common

import android.app.Activity
import android.app.Application
import android.os.Bundle

class InstrumentationActivityCallback(
    private val toggleableTracker: ToggleableTracker,
) : Application.ActivityLifecycleCallbacks {
    @Volatile
    var isActive: Boolean = true

    override fun onActivityResumed(activity: Activity) {
        if (!isActive) return
        toggleableTracker.startTracking(activity.window)
    }

    override fun onActivityPaused(activity: Activity) {
        if (!isActive) return
        toggleableTracker.stopTracking(activity.window)
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) { }

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) {
    }

    override fun onActivityDestroyed(activity: Activity) {}
}
