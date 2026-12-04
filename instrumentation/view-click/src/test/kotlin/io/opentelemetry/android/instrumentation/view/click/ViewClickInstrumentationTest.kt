/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.view.click

import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.Window.Callback
import androidx.test.ext.junit.runners.AndroidJUnit4
import fastForwardDoubleTapTimeout
import getDoubleTapSequence
import getSingleTapSequence
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.semconv.HwAttributes.HW_POINTER_BUTTON_KEY
import io.opentelemetry.android.semconv.HwAttributes.HW_POINTER_CLICKS_KEY
import io.opentelemetry.android.semconv.HwAttributes.HW_POINTER_TYPE_KEY
import io.opentelemetry.android.semconv.events.AppScreenClickEvent.Companion.APP_SCREEN_CLICK_EVENT_NAME
import io.opentelemetry.android.semconv.events.AppWidgetClickEvent.Companion.APP_WIDGET_CLICK_EVENT_NAME
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey.longKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_COORDINATE_X
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_COORDINATE_Y
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_WIDGET_ID
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_WIDGET_NAME
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.toOtelKotlinApi
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import mockView
import org.junit.Before
import org.junit.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@ExtendWith(MockKExtension::class)
@Suppress("LargeClass")
class ViewClickInstrumentationTest {
    private lateinit var openTelemetryRule: OpenTelemetryRule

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
        openTelemetryRule = OpenTelemetryRule.create()
        MockKAnnotations.init(this, relaxUnitFun = true)
    }

    private val clicksKey = HW_POINTER_CLICKS_KEY
    private val toolTypeKey = HW_POINTER_TYPE_KEY
    private val buttonKey = HW_POINTER_BUTTON_KEY

    @Test
    fun capture_view_click() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val singleTapSequence = getSingleTapSequence(250f, 50f)
        val motionEvent = singleTapSequence[0]

        val mockView = mockView<View>(10012, motionEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(
            singleTapSequence[0],
        )
        wrapperCapturingSlot.captured.dispatchTouchEvent(
            singleTapSequence[1],
        )
        fastForwardDoubleTapTimeout()

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), motionEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), motionEvent.y.toLong()),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
        assertClickEventScopes()
    }

    private fun assertClickEventScopes() {
        assertThat(openTelemetryRule.logRecords).allSatisfy { record ->
            assertThat(record.instrumentationScopeInfo.name).isEqualTo("io.opentelemetry.android.instrumentation.view.click")
        }
    }

    @Test
    fun capture_view_click_in_viewGroup() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val singleTapSequence = getSingleTapSequence(250f, 50f)
        val motionEvent = singleTapSequence[0]
        val mockView = mockView<View>(10012, motionEvent)
        val mockViewGroup =
            mockView<ViewGroup>(10013, motionEvent, clickable = false) {
                every { it.childCount } returns 1
                every { it.getChildAt(any()) } returns mockView
            }

        every { window.decorView } returns mockViewGroup
        viewClickActivityCallback.onActivityResumed(activity)

        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(singleTapSequence[0])

        wrapperCapturingSlot.captured.dispatchTouchEvent(singleTapSequence[1])
        fastForwardDoubleTapTimeout()

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), motionEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), motionEvent.y.toLong()),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun not_captured_view_click_in_viewGroup() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val singleTapSequence = getSingleTapSequence(250f, 50f)
        val motionEvent = singleTapSequence[0]
        val mockView = mockView<View>(10012, motionEvent, hitOffset = intArrayOf(50, 30))
        val mockViewGroup =
            mockView<ViewGroup>(10013, motionEvent, clickable = false) {
                every { it.childCount } returns 1
                every { it.getChildAt(any()) } returns mockView
            }

        every { window.decorView } returns mockViewGroup

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(
            singleTapSequence[0],
        )
        wrapperCapturingSlot.captured.dispatchTouchEvent(
            singleTapSequence[1],
        )
        fastForwardDoubleTapTimeout()

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(1)

        val event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), motionEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), motionEvent.y.toLong()),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun not_captured_view_click_for_down_event() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN, 250f, 50f, 0)

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(
            motionEvent,
        )

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(0)
    }

    @Test
    fun capture_view_double_tap() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val doubleTapSequence = getDoubleTapSequence(250f, 50f)
        val initialDownEvent = doubleTapSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        for (motionEvent in doubleTapSequence) {
            wrapperCapturingSlot.captured.dispatchTouchEvent(motionEvent)
        }
        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun capture_view_double_tap_button_state() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val doubleTapSequence = getDoubleTapSequence(250f, 50f, MotionEvent.TOOL_TYPE_MOUSE, MotionEvent.BUTTON_PRIMARY)
        val initialDownEvent = doubleTapSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        for (motionEvent in doubleTapSequence) {
            wrapperCapturingSlot.captured.dispatchTouchEvent(motionEvent)
        }
        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "mouse"),
                equalTo(buttonKey, "primary"),
            )

        event = events[1]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "mouse"),
                equalTo(buttonKey, "primary"),
            )
    }

    @Test
    fun capture_view_single_tap_button_state() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val singleTapSequence = getSingleTapSequence(250f, 50f, MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.BUTTON_STYLUS_SECONDARY)
        val motionEvent = singleTapSequence[0]

        val mockView = mockView<View>(10012, motionEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(singleTapSequence[0])
        wrapperCapturingSlot.captured.dispatchTouchEvent(singleTapSequence[1])
        fastForwardDoubleTapTimeout()

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), motionEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), motionEvent.y.toLong()),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "stylus"),
                equalTo(buttonKey, "secondary"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "stylus"),
                equalTo(buttonKey, "secondary"),
            )
    }

    @Test
    fun capture_view_single_tap_when_double_tap_timeout_exceeded() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val doubleTapSequence = getDoubleTapSequence(250f, 50f, exceedTimeOut = true)
        val initialDownEvent = doubleTapSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent)
        every { window.decorView } returns mockView

        viewClickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        wrapperCapturingSlot.captured.dispatchTouchEvent(doubleTapSequence[0])
        wrapperCapturingSlot.captured.dispatchTouchEvent(doubleTapSequence[1])
        fastForwardDoubleTapTimeout()
        wrapperCapturingSlot.captured.dispatchTouchEvent(doubleTapSequence[2])
        wrapperCapturingSlot.captured.dispatchTouchEvent(doubleTapSequence[3])

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 1.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun not_captured_view_double_tap_in_viewGroup() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val doubleTapSequence = getDoubleTapSequence(250f, 50f)
        val initialDownEvent = doubleTapSequence[0]

        val mockView = mockView<View>(10012, initialDownEvent, hitOffset = intArrayOf(50, 30))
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

        for (motionEvent in doubleTapSequence) {
            wrapperCapturingSlot.captured.dispatchTouchEvent(motionEvent)
        }

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(1)

        val event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Suppress("LongMethod")
    @Test
    fun capture_view_double_tap_in_viewGroup() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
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

        val doubleTapSequence = getDoubleTapSequence(250f, 50f)
        val initialDownEvent = doubleTapSequence[0]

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

        for (motionEvent in doubleTapSequence) {
            wrapperCapturingSlot.captured.dispatchTouchEvent(motionEvent)
        }

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), initialDownEvent.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), initialDownEvent.y.toLong()),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "finger"),
            )

        event = events[1]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(longKey(APP_SCREEN_COORDINATE_X), mockView.x.toLong()),
                equalTo(longKey(APP_SCREEN_COORDINATE_Y), mockView.y.toLong()),
                equalTo(stringKey(APP_WIDGET_ID), mockView.id.toString()),
                equalTo(stringKey(APP_WIDGET_NAME), "10012"),
                equalTo(clicksKey, 2.toLong()),
                equalTo(toolTypeKey, "finger"),
            )
    }

    @Test
    fun unregister_callbacks_and_stop_tracking_on_uninstall() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
        every { window.callback } returns callback
        every { callback.dispatchTouchEvent(any()) } returns false
        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit
        every { application.unregisterActivityLifecycleCallbacks(any()) } returns Unit

        val instrumentation = ViewClickInstrumentation()
        instrumentation.install(application, openTelemetryRum)

        verify {
            application.registerActivityLifecycleCallbacks(capture(callbackCapturingSlot))
        }

        val clickActivityCallback = callbackCapturingSlot.captured
        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        var currentCallback: Callback = callback
        every { window.callback } answers { currentCallback }
        every { window.callback = any() } answers { currentCallback = firstArg() }

        clickActivityCallback.onActivityResumed(activity)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }
        assertThat(currentCallback).isInstanceOf(WindowCallbackWrapper::class.java)

        instrumentation.uninstall(application, openTelemetryRum)

        verify {
            application.unregisterActivityLifecycleCallbacks(clickActivityCallback)
        }
        assertThat(currentCallback).isSameAs(callback)
    }

    @Test
    fun uninstall_before_install_is_safe_noop() {
        val openTelemetryRum = mockk<OpenTelemetryRum>()
        val instrumentation = ViewClickInstrumentation()

        instrumentation.uninstall(application, openTelemetryRum)

        verify(exactly = 0) {
            application.unregisterActivityLifecycleCallbacks(any())
        }
    }

    @Test
    fun non_application_context_is_safe_noop() {
        val nonAppContext = mockk<android.content.Context>()
        val openTelemetryRum = mockk<OpenTelemetryRum>()
        val instrumentation = ViewClickInstrumentation()

        instrumentation.install(nonAppContext, openTelemetryRum)
        instrumentation.uninstall(nonAppContext, openTelemetryRum)

        verify(exactly = 0) {
            application.registerActivityLifecycleCallbacks(any())
            application.unregisterActivityLifecycleCallbacks(any())
        }
    }

    @Test
    fun generate_click_ignored_after_stop_tracking() {
        every { window.callback } returns callback
        every { window.callback = any() } returns Unit

        val generator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger =
                    openTelemetryRule.openTelemetry
                        .toOtelKotlinApi()
                        .loggerProvider
                        .getLogger("test"),
            )
        generator.startTracking(window)
        generator.stopTracking()

        val motionEvent = MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, 10f, 10f, 0)
        generator.generateClick(motionEvent)

        assertThat(openTelemetryRule.logRecords).isEmpty()
    }

    @Test
    fun callback_dispatched_after_uninstall_does_not_restart_tracking() {
        val openTelemetryRum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { sessionProvider } returns mockk<SessionProvider>()
                every { clock } returns Clock.getDefault()
            }

        val callbackCapturingSlot = slot<ViewClickActivityCallback>()
        var currentCallback: Callback = callback
        every { window.callback } answers { currentCallback }
        every { window.callback = any() } answers { currentCallback = firstArg() }
        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit
        every { application.unregisterActivityLifecycleCallbacks(any()) } returns Unit

        val instrumentation = ViewClickInstrumentation()
        instrumentation.install(application, openTelemetryRum)

        verify {
            application.registerActivityLifecycleCallbacks(capture(callbackCapturingSlot))
        }

        val clickActivityCallback = callbackCapturingSlot.captured

        instrumentation.uninstall(application, openTelemetryRum)

        clickActivityCallback.onActivityResumed(activity)

        assertThat(currentCallback).isSameAs(callback)
    }

    @Test
    fun start_tracking_serialized_with_teardown_does_not_leave_wrapper_attached() {
        val originalCallback = callback
        var currentCallback: Callback = originalCallback
        val windowCallbackAccessStarted = CountDownLatch(1)
        val allowWindowCallbackAccess = CountDownLatch(1)

        every { window.callback } answers {
            windowCallbackAccessStarted.countDown()
            allowWindowCallbackAccess.await(5, TimeUnit.SECONDS)
            currentCallback
        }
        every { window.callback = any() } answers {
            currentCallback = firstArg()
        }

        val generator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger =
                    openTelemetryRule.openTelemetry
                        .toOtelKotlinApi()
                        .loggerProvider
                        .getLogger("test"),
            )

        val executor = Executors.newFixedThreadPool(2)
        try {
            val startFuture =
                executor.submit {
                    generator.startTracking(window)
                }

            assertThat(windowCallbackAccessStarted.await(5, TimeUnit.SECONDS)).isTrue()

            val teardownWorkerStarted = CountDownLatch(1)
            val teardownFuture =
                executor.submit {
                    teardownWorkerStarted.countDown()
                    generator.teardown()
                }

            assertThat(teardownWorkerStarted.await(5, TimeUnit.SECONDS)).isTrue()
            assertThat(teardownFuture.isDone).isFalse()

            allowWindowCallbackAccess.countDown()

            startFuture.get(5, TimeUnit.SECONDS)
            teardownFuture.get(5, TimeUnit.SECONDS)

            assertThat(currentCallback).isSameAs(originalCallback)
            assertThat(generator.isActive).isFalse()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun overlapping_activity_pause_does_not_stop_tracking_active_window() {
        val windowA = mockk<Window>()
        val callbackA = mockk<Callback>()
        var currentCallbackA: Callback = callbackA
        every { windowA.callback } answers { currentCallbackA }
        every { windowA.callback = any() } answers { currentCallbackA = firstArg() }

        val windowB = mockk<Window>()
        val callbackB = mockk<Callback>()
        var currentCallbackB: Callback = callbackB
        every { windowB.callback } answers { currentCallbackB }
        every { windowB.callback = any() } answers { currentCallbackB = firstArg() }

        val activityA =
            mockk<Activity> {
                every { window } returns windowA
            }
        val activityB =
            mockk<Activity> {
                every { window } returns windowB
            }

        val generator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger =
                    openTelemetryRule.openTelemetry
                        .toOtelKotlinApi()
                        .loggerProvider
                        .getLogger("test"),
            )
        val activityCallback = ViewClickActivityCallback(generator)

        activityCallback.onActivityResumed(activityA)
        assertThat(currentCallbackA).isInstanceOf(WindowCallbackWrapper::class.java)

        activityCallback.onActivityResumed(activityB)
        assertThat(currentCallbackA).isSameAs(callbackA)
        assertThat(currentCallbackB).isInstanceOf(WindowCallbackWrapper::class.java)

        activityCallback.onActivityPaused(activityA)
        assertThat(currentCallbackA).isSameAs(callbackA)
        assertThat(currentCallbackB).isInstanceOf(WindowCallbackWrapper::class.java)

        activityCallback.onActivityPaused(activityB)
        assertThat(currentCallbackB).isSameAs(callbackB)
    }

    @Test
    fun start_tracking_does_not_double_wrap_existing_window_callback() {
        var currentCallback: Callback = callback
        every { window.callback } answers { currentCallback }
        every { window.callback = any() } answers { currentCallback = firstArg() }

        val generator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger =
                    openTelemetryRule.openTelemetry
                        .toOtelKotlinApi()
                        .loggerProvider
                        .getLogger("test"),
            )

        generator.startTracking(window)
        val firstWrapper = currentCallback
        assertThat(firstWrapper).isInstanceOf(WindowCallbackWrapper::class.java)

        generator.startTracking(window)
        assertThat(currentCallback).isSameAs(firstWrapper)
        assertThat((currentCallback as WindowCallbackWrapper).unwrap()).isSameAs(callback)

        generator.stopTracking(window)
        assertThat(currentCallback).isSameAs(callback)
    }

    @Test
    fun stop_tracking_different_window_does_not_stop_active_window() {
        var currentCallbackA: Callback = callback
        every { window.callback } answers { currentCallbackA }
        every { window.callback = any() } answers { currentCallbackA = firstArg() }

        val otherWindow = mockk<Window>()
        val otherCallback = mockk<Callback>()
        every { otherWindow.callback } returns otherCallback

        val generator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger =
                    openTelemetryRule.openTelemetry
                        .toOtelKotlinApi()
                        .loggerProvider
                        .getLogger("test"),
            )

        generator.startTracking(window)
        generator.stopTracking(otherWindow)

        assertThat(currentCallbackA).isInstanceOf(WindowCallbackWrapper::class.java)
    }

    @Test
    fun start_tracking_replaces_wrapper_owned_by_different_generator() {
        var currentCallback: Callback = callback
        every { window.callback } answers { currentCallback }
        every { window.callback = any() } answers { currentCallback = firstArg() }

        val kotlinLogger =
            openTelemetryRule.openTelemetry
                .toOtelKotlinApi()
                .loggerProvider
                .getLogger("test")
        val oldGenerator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger = kotlinLogger,
            )
        val newGenerator =
            ViewClickEventGenerator(
                eventLogger = openTelemetryRule.openTelemetry.logsBridge.get("test"),
                clickEventLogger = kotlinLogger,
            )

        val staleWrapper = WindowCallbackWrapper(callback, oldGenerator)
        currentCallback = staleWrapper

        newGenerator.startTracking(window)

        assertThat(currentCallback).isInstanceOf(WindowCallbackWrapper::class.java)
        val activeWrapper = currentCallback as WindowCallbackWrapper
        assertThat(activeWrapper).isNotSameAs(staleWrapper)
        assertThat(activeWrapper.isOwnedBy(newGenerator)).isTrue()
        assertThat(activeWrapper.unwrap()).isSameAs(callback)

        oldGenerator.stopTracking(window)
        assertThat(currentCallback).isSameAs(activeWrapper)

        newGenerator.stopTracking(window)
        assertThat(currentCallback).isSameAs(callback)
    }
}
