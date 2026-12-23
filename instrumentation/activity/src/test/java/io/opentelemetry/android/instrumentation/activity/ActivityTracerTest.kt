/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity

import android.app.Activity
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.android.instrumentation.activity.startup.AppStartupTimer
import io.opentelemetry.android.instrumentation.activity.startup.TestAndroidClock
import io.opentelemetry.android.instrumentation.common.ActiveSpan
import io.opentelemetry.android.internal.services.visiblescreen.VisibleScreenTracker
import io.opentelemetry.android.semconv.AppAttributes.APP_SCREEN_PREVIOUS_NAME_KEY
import io.opentelemetry.android.semconv.StartAttributes.START_TYPE_KEY
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_NAME
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import io.opentelemetry.sdk.trace.data.SpanData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(IncubatingApi::class)
@ExtendWith(MockKExtension::class)
class ActivityTracerTest {
    private companion object {
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    private lateinit var tracer: Tracer

    @RelaxedMockK
    private lateinit var visibleScreenTracker: VisibleScreenTracker
    private val appStartupTimer = AppStartupTimer()
    private lateinit var activeSpan: ActiveSpan

    @BeforeEach
    fun setup() {
        tracer = otelTesting.openTelemetry.getTracer("testTracer")
        activeSpan = ActiveSpan(visibleScreenTracker::previouslyVisibleScreen)
        every { visibleScreenTracker.previouslyVisibleScreen } returns null
    }

    @Test
    fun restart_nonInitialActivity() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                startupState = ActivityTracer.StartupState("FirstActivity"),
            )
        trackableTracer.initiateRestartSpanIfNecessary(false)
        trackableTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("Restarted", span.name)
        assertNull(span.attributes.get(START_TYPE_KEY))
    }

    @Test
    fun restart_initialActivity() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                startupState = ActivityTracer.StartupState("Activity"),
            )
        trackableTracer.initiateRestartSpanIfNecessary(false)
        trackableTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("AppStart", span.name)
        assertEquals("hot", span.attributes.get(START_TYPE_KEY))
    }

    @Test
    fun restart_initialActivity_multiActivityApp() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                startupState = ActivityTracer.StartupState("Activity"),
            )
        trackableTracer.initiateRestartSpanIfNecessary(true)
        trackableTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("Restarted", span.name)
        assertNull(span.attributes.get(START_TYPE_KEY))
    }

    @Test
    fun create_nonInitialActivity() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                startupState = ActivityTracer.StartupState("FirstActivity"),
            )

        trackableTracer.startActivityCreation()
        trackableTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("Created", span.name)
        assertNull(span.attributes.get(START_TYPE_KEY))
    }

    @Test
    fun create_initialActivity() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                startupState = ActivityTracer.StartupState("Activity"),
            )
        trackableTracer.startActivityCreation()
        trackableTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("AppStart", span.name)
        assertEquals("warm", span.attributes.get(START_TYPE_KEY))
    }

    @Test
    fun create_initialActivity_firstTime() {
        appStartupTimer.start(tracer, TestAndroidClock)
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
            )
        trackableTracer.startActivityCreation()
        trackableTracer.endActiveSpan()
        appStartupTimer.end()

        val spans = otelTesting.spans
        assertEquals(2, spans.size)

        val appStartSpan = spans[0]
        assertEquals("AppStart", appStartSpan.name)
        assertEquals("cold", appStartSpan.attributes.get(START_TYPE_KEY))

        val innerSpan = spans[1]
        assertEquals("Created", innerSpan.name)
    }

    @Test
    fun addPreviousScreen_noPrevious() {
        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
            )

        trackableTracer.startSpanIfNoneInProgress("starting")
        trackableTracer.addPreviousScreenAttribute()
        trackableTracer.endActiveSpan()

        val span = this.singleSpan
        assertNull(span.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))
    }

    @Test
    fun addPreviousScreen_currentSameAsPrevious() {
        val visibleScreenTracker = mockk<VisibleScreenTracker>(relaxed = true)
        every { visibleScreenTracker.previouslyVisibleScreen } returns "Activity"

        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
            )

        trackableTracer.startSpanIfNoneInProgress("starting")
        trackableTracer.addPreviousScreenAttribute()
        trackableTracer.endActiveSpan()

        val span = this.singleSpan
        assertNull(span.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))
    }

    @Test
    fun addPreviousScreen() {
        every { visibleScreenTracker.previouslyVisibleScreen } returns "previousScreen"

        val trackableTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
            )

        trackableTracer.startSpanIfNoneInProgress("starting")
        trackableTracer.addPreviousScreenAttribute()
        trackableTracer.endActiveSpan()

        val span = this.singleSpan
        assertEquals(
            "previousScreen",
            span.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY),
        )
    }

    @Test
    fun testScreenName() {
        val activityTracer =
            ActivityTracer(
                activity = mockk<Activity>(),
                activeSpan = activeSpan,
                tracer = tracer,
                appStartupTimer = appStartupTimer,
                screenName = "squarely",
            )
        activityTracer.startActivityCreation()
        activityTracer.endActiveSpan()
        val span = this.singleSpan
        assertEquals("squarely", span.attributes.get(stringKey(APP_SCREEN_NAME)))
    }

    private val singleSpan: SpanData
        get() {
            val generatedSpans =
                otelTesting.spans
            assertEquals(1, generatedSpans.size)
            return generatedSpans[0]
        }
}
