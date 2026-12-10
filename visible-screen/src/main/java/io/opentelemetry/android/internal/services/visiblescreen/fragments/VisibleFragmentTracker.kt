/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.visiblescreen.fragments

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import io.opentelemetry.android.internal.services.visiblescreen.VisibleScreenTrackerImpl

internal class VisibleFragmentTracker(
    private val visibleScreenTracker: VisibleScreenTrackerImpl,
) : FragmentManager.FragmentLifecycleCallbacks() {
    override fun onFragmentResumed(
        fm: FragmentManager,
        f: Fragment,
    ) {
        visibleScreenTracker.fragmentResumed(f)
    }

    override fun onFragmentPaused(
        fm: FragmentManager,
        f: Fragment,
    ) {
        visibleScreenTracker.fragmentPaused(f)
    }
}
