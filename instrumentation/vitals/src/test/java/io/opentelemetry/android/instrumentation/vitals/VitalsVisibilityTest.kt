/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.app.Activity
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifySequence
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import org.junit.jupiter.api.Test

class VitalsVisibilityTest {
    private val listener = mockk<ApplicationStateListener>(relaxed = true)
    private val visibility = VitalsVisibility(listener)
    private val activity = mockk<Activity>(relaxed = true)

    @Test
    fun `starts in an already visible app and follows a quick return before process stop`() {
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        visibility.onActivityStarted(activity)
        visibility.onActivityStopped(activity)
        visibility.onStop(mockk())

        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `process start does not double count an activity we already saw`() {
        visibility.onActivityStarted(activity)
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)

        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `a second activity starting before the first stops keeps the window open`() {
        val next = mockk<Activity>(relaxed = true)
        visibility.onActivityStarted(activity)
        visibility.onStart(mockk())
        visibility.onActivityStarted(next)
        visibility.onActivityStopped(activity)
        verify(exactly = 0) { listener.onApplicationBackgrounded() }
        visibility.onActivityStopped(next)

        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `process start covers a missed activity start during installation and navigation`() {
        val next = mockk<Activity>(relaxed = true)
        visibility.onStart(mockk())
        visibility.onActivityStarted(next)
        visibility.onActivityStopped(activity)
        verify(exactly = 0) { listener.onApplicationBackgrounded() }

        visibility.onActivityStopped(next)
        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `closing a translucent activity leaves the activity visible at install on screen`() {
        val overlay = mockk<Activity>(relaxed = true)
        visibility.onStart(mockk())
        visibility.onActivityStarted(overlay)
        visibility.onActivityStopped(overlay)
        verify(exactly = 0) { listener.onApplicationBackgrounded() }

        visibility.onActivityStopped(activity)
        verify(exactly = 1) { listener.onApplicationBackgrounded() }
    }

    @Test
    fun `rotation keeps the window open until the replacement activity stops`() {
        every { activity.isChangingConfigurations } returns true
        val replacement = mockk<Activity>(relaxed = true)
        visibility.onActivityStarted(activity)
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        visibility.onActivityStarted(replacement)
        verify(exactly = 0) { listener.onApplicationBackgrounded() }

        visibility.onActivityStopped(replacement)
        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `process stop closes the window if the replacement activity never starts`() {
        every { activity.isChangingConfigurations } returns true
        visibility.onActivityStarted(activity)
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        verify(exactly = 0) { listener.onApplicationBackgrounded() }

        visibility.onStop(mockk())
        verify(exactly = 1) { listener.onApplicationBackgrounded() }
    }
}
