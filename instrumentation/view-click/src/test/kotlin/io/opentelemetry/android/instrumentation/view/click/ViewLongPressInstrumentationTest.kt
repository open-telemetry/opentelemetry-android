/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.view.click

import android.app.Activity
import android.app.Application
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.Window.Callback
import androidx.test.ext.junit.runners.AndroidJUnit4
import fastForwardLongPressTimeout
import getLongPressSequence
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.common.InstrumentationActivityCallback
import io.opentelemetry.android.instrumentation.common.WindowCallbackWrapper
import io.opentelemetry.android.semconv.HwAttributes.HW_POINTER_BUTTON_KEY
import io.opentelemetry.android.semconv.HwAttributes.HW_POINTER_TYPE_KEY
import io.opentelemetry.android.semconv.events.AppScreenLongpressEvent.Companion.APP_SCREEN_LONGPRESS_EVENT_NAME
import io.opentelemetry.android.semconv.events.AppWidgetLongpressEvent.Companion.APP_WIDGET_LONGPRESS_EVENT_NAME
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.android.test.common.OpenTelemetryTestRule
import io.opentelemetry.api.common.AttributeKey.longKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_COORDINATE_X
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_COORDINATE_Y
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_WIDGET_ID
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_WIDGET_NAME
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import mockView
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.runner.RunWith

@OptIn(IncubatingApi::class)
@RunWith(AndroidJUnit4::class)
@ExtendWith(MockKExtension::class)
class ViewLongPressInstrumentationTest {
    @get:Rule
    val openTelemetryRule = OpenTelemetryTestRule()

    @MockK
    lateinit var window: Window

    @MockK
    lateinit var callback: Callback

    @MockK
    lateinit var activity: Activity

    @MockK
    lateinit var application: Application

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
    }

    private val toolTypeKey = HW_POINTER_TYPE_KEY

    private fun dispatchLongPress(longPressSequence: Array<MotionEvent>): View {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { androidClock } returns TestAndroidClock
            }

        val callbackCapturingSlot = slot<InstrumentationActivityCallback>()
        every { window.callback } returns callback
        every { callback.dispatchTouchEvent(any()) } returns false

        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit

        ViewClickInstrumentation().install(application, openTelemetryRum)

        verify {
            application.registerActivityLifecycleCallbacks(capture(callbackCapturingSlot))
        }

        val viewClickActivityCallback = callbackCapturingSlot.captured
        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        every { window.callback = any() } returns Unit

        val motionEvent = longPressSequence[0]

        val mockView = mockView<View>(10012, motionEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(
            longPressSequence[0],
        )
        fastForwardLongPressTimeout()
        wrapperCapturingSlot.captured.dispatchTouchEvent(
            longPressSequence[1],
        )
        return mockView
    }

    @Test
    fun capture_mouse_button_on_long_press() {
        dispatchLongPress(getLongPressSequence(250f, 50f, MotionEvent.TOOL_TYPE_MOUSE, MotionEvent.BUTTON_PRIMARY))

        val events = openTelemetryRule.logRecords
        assertThat(events.map { it.eventName }).containsExactly(APP_SCREEN_LONGPRESS_EVENT_NAME, APP_WIDGET_LONGPRESS_EVENT_NAME)
        assertThat(events).allSatisfy { event ->
            assertThat(event.attributes[HW_POINTER_BUTTON_KEY]).isEqualTo("primary")
        }
    }

    @Test
    fun capture_view_long_press() {
        val longPressSequence = getLongPressSequence(250f, 50f)
        val motionEvent = longPressSequence[0]
        val mockView = dispatchLongPress(longPressSequence)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), motionEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), motionEvent.y.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun capture_view_single_tap_when_too_short_for_long_press() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { androidClock } returns TestAndroidClock
            }

        val callbackCapturingSlot = slot<InstrumentationActivityCallback>()
        every { window.callback } returns callback
        every { callback.dispatchTouchEvent(any()) } returns false

        every { activity.window } returns window
        every { window.context } returns application
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit

        ViewClickInstrumentation().install(application, openTelemetryRum)

        verify {
            application.registerActivityLifecycleCallbacks(capture(callbackCapturingSlot))
        }

        val viewClickActivityCallback = callbackCapturingSlot.captured
        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        every { window.callback = any() } returns Unit

        val longPressSequence = getLongPressSequence(250f, 50f, stayDownLongEnough = false)
        val initialDownEvent = longPressSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(longPressSequence[0])
        fastForwardLongPressTimeout()
        wrapperCapturingSlot.captured.dispatchTouchEvent(longPressSequence[1])

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun capture_view_long_press_in_viewGroup() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { androidClock } returns TestAndroidClock
            }

        val callbackCapturingSlot = slot<InstrumentationActivityCallback>()
        every { window.callback } returns callback
        every { callback.dispatchTouchEvent(any()) } returns false

        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit

        ViewClickInstrumentation().install(application, openTelemetryRum)
        verify {
            application.registerActivityLifecycleCallbacks(capture(callbackCapturingSlot))
        }

        val viewClickActivityCallback = callbackCapturingSlot.captured
        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        every { window.callback = any() } returns Unit

        val longPressSequence = getLongPressSequence(250f, 50f)
        val initialDownEvent = longPressSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent)
        val mockViewGroup =
            mockView<ViewGroup>(10013, initialDownEvent, clickable = false) {
                every { it.childCount } returns 1
                every { it.getChildAt(any()) } returns mockView
            }

        every { window.decorView } returns mockViewGroup
        viewClickActivityCallback.onActivityResumed(activity)

        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(longPressSequence[0])
        fastForwardLongPressTimeout()
        wrapperCapturingSlot.captured.dispatchTouchEvent(longPressSequence[1])

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_WIDGET_LONGPRESS_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(toolTypeKey, "finger"),
            )
    }
}
