/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity

import android.app.Activity
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicReference

internal class ActivityTracerCacheTest {
    private lateinit var activity: Activity
    private lateinit var activityTracer: ActivityTracer
    private lateinit var tracerCreator: (Activity, ActivityTracer.StartupState) -> ActivityTracer
    private lateinit var initialActivity: AtomicReference<String>

    @BeforeEach
    fun setup() {
        activity = mockk()
        activityTracer = mockk()
        tracerCreator = mockk()
        initialActivity = AtomicReference()
    }

    @Test
    fun addEventNewActivity() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.addEvent(any()) } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        val result = underTest.addEvent(activity, "beep")

        assertThat(result).isSameAs(activityTracer)
        verify { activityTracer.addEvent("beep") }
    }

    @Test
    fun addEventExistingActivity() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.addEvent(any()) } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        val result1 = underTest.addEvent(activity, "beep1")
        val result2 = underTest.addEvent(activity, "beep2")
        val result3 = underTest.addEvent(activity, "beep3")

        assertThat(result1).isSameAs(activityTracer)
        assertThat(result2).isSameAs(activityTracer)
        assertThat(result3).isSameAs(activityTracer)

        verify {
            activityTracer.addEvent("beep1")
            activityTracer.addEvent("beep2")
            activityTracer.addEvent("beep3")
            tracerCreator(activity, any())
        }
    }

    @Test
    fun startSpanIfNoneInProgress() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.startSpanIfNoneInProgress("wrenchy") } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        val result = underTest.startSpanIfNoneInProgress(activity, "wrenchy")

        assertThat(result).isSameAs(activityTracer)
        verify { activityTracer.startSpanIfNoneInProgress("wrenchy") }
    }

    @Test
    fun initiateRestartSpanIfNecessary_singleActivity() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.initiateRestartSpanIfNecessary(false) } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        val result = underTest.initiateRestartSpanIfNecessary(activity)

        assertThat(result).isSameAs(activityTracer)
        verify(exactly = 1) { activityTracer.initiateRestartSpanIfNecessary(false) }
    }

    @Test
    fun initiateRestartSpanIfNecessary_multiActivity() {
        val activity2: Activity = object : Activity() {}
        val activityTracer2: ActivityTracer = mockk(relaxed = true)

        every { tracerCreator(activity, any()) } returns activityTracer
        every { tracerCreator(activity2, any()) } returns activityTracer2
        every { activityTracer.addEvent(any()) } returns activityTracer
        every { activityTracer.initiateRestartSpanIfNecessary(true) } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        underTest.addEvent(activity, "foo")
        underTest.addEvent(activity2, "bar")
        underTest.endActivityTracing(activity2)
        val result = underTest.initiateRestartSpanIfNecessary(activity)

        assertThat(result).isSameAs(activityTracer)
        verify { activityTracer.initiateRestartSpanIfNecessary(true) }
    }

    @Test
    fun failedTracerCreationDoesNotChangeStartupHistory() {
        val activity2: Activity = object : Activity() {}
        every { tracerCreator(activity, any()) } returns activityTracer
        every { tracerCreator(activity2, any()) } throws IllegalStateException("boom")
        every { activityTracer.addEvent(any()) } returns activityTracer
        every { activityTracer.initiateRestartSpanIfNecessary(false) } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        underTest.addEvent(activity, "first")
        assertThatThrownBy { underTest.addEvent(activity2, "second") }.isInstanceOf(IllegalStateException::class.java)

        underTest.initiateRestartSpanIfNecessary(activity)
        verify(exactly = 1) { activityTracer.initiateRestartSpanIfNecessary(false) }
    }

    @Test
    fun activityInstancesHaveSeparateTracersAndShareStartupState() {
        val activity2 = mockk<Activity>()
        val activityTracer2 = mockk<ActivityTracer>(relaxed = true)
        val startupStates = mutableListOf<ActivityTracer.StartupState>()
        every { tracerCreator(activity, capture(startupStates)) } returns activityTracer
        every { tracerCreator(activity2, capture(startupStates)) } returns activityTracer2
        every { activityTracer.addEvent(any()) } returns activityTracer
        every { activityTracer2.addEvent(any()) } returns activityTracer2
        every { activityTracer.endActiveSpan() } returns Unit

        val underTest = ActivityTracerCache(tracerCreator)
        assertThat(underTest.addEvent(activity, "first")).isSameAs(activityTracer)
        assertThat(underTest.addEvent(activity2, "second")).isSameAs(activityTracer2)

        underTest.endActivityTracing(activity)
        underTest.addEvent(activity, "recreated")
        underTest.addEvent(activity2, "still active")

        verify(exactly = 2) { tracerCreator(activity, any()) }
        verify(exactly = 1) { tracerCreator(activity2, any()) }
        verify(exactly = 1) { activityTracer.endActiveSpan() }
        assertThat(startupStates).hasSize(3)
        assertThat(startupStates).allMatch { it === startupStates.first() }
    }

    @Test
    fun activityTracerIsEvictedEvenWhenEndingSpanThrows() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.addEvent(any()) } returns activityTracer
        every { activityTracer.endActiveSpan() } throws IllegalStateException("boom")

        val underTest = ActivityTracerCache(tracerCreator)
        underTest.addEvent(activity, "first")
        assertThatThrownBy { underTest.endActivityTracing(activity) }.isInstanceOf(IllegalStateException::class.java)
        underTest.addEvent(activity, "second")

        verify(exactly = 2) { tracerCreator(activity, any()) }
    }

    @Test
    fun startActivityCreation() {
        every { tracerCreator(activity, any()) } returns activityTracer
        every { activityTracer.startActivityCreation() } returns activityTracer

        val underTest = ActivityTracerCache(tracerCreator)
        val result = underTest.startActivityCreation(activity)

        assertThat(result).isSameAs(activityTracer)
        verify { activityTracer.startActivityCreation() }
    }
}
