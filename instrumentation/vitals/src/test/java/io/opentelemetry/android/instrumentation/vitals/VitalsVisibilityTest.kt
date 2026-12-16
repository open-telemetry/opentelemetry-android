/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.app.Activity
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifySequence
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(AndroidJUnit4::class)
class VitalsVisibilityTest {
    private val listener = mockk<ApplicationStateListener>(relaxed = true)
    private val visibility = VitalsVisibility(listener)
    private val activity = mockk<Activity>(relaxed = true)

    @Test
    fun `starts in an already visible app and follows a quick return before process stop`() {
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        visibility.onActivityStarted(activity)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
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
    fun `install during delayed process stop followed by a quick reopen does not leave a phantom activity`() {
        visibility.onStart(mockk())
        visibility.onActivityStarted(activity)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1800))
        visibility.onActivityStopped(activity)
        // The two-second memory event would fire before the delayed process stop.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        verify(exactly = 1) { listener.onApplicationBackgrounded() }
        visibility.onStop(mockk())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        verify(exactly = 1) { listener.onApplicationForegrounded() }
    }

    @Test
    fun `late install with two visible activities resumes sampling when only one stops`() {
        val other = mockk<Activity>(relaxed = true)
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        verify(exactly = 1) { listener.onApplicationBackgrounded() }
        // The process remains started because the other activity is still visible.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        verify(exactly = 2) { listener.onApplicationForegrounded() }

        visibility.onActivityStopped(other)
        visibility.onStop(mockk())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        verify(exactly = 2) { listener.onApplicationForegrounded() }
        verify(exactly = 2) { listener.onApplicationBackgrounded() }
    }

    @Test
    fun `uninstall cancels a pending visibility recheck`() {
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        visibility.cancelRecheck()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

        verifySequence {
            listener.onApplicationForegrounded()
            listener.onApplicationBackgrounded()
        }
    }

    @Test
    fun `process start does not double count an activity we already saw`() {
        visibility.onActivityStarted(activity)
        visibility.onStart(mockk())
        visibility.onActivityStopped(activity)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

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
    fun `closing a translucent activity resumes sampling if the original activity stays visible`() {
        val overlay = mockk<Activity>(relaxed = true)
        visibility.onStart(mockk())
        visibility.onActivityStarted(overlay)
        visibility.onActivityStopped(overlay)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        verify(exactly = 2) { listener.onApplicationForegrounded() }

        visibility.onActivityStopped(activity)
        verify(exactly = 2) { listener.onApplicationBackgrounded() }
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
