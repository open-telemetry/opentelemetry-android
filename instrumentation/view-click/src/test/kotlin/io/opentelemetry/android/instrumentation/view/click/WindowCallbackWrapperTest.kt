/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.view.click

import android.app.Activity
import android.app.Application
import android.view.MotionEvent
import android.view.Window
import android.view.Window.Callback
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.instrumentation.common.TouchEventConsumer
import io.opentelemetry.android.instrumentation.common.WindowCallbackWrapper
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WindowCallbackWrapperTest {
    private val event = mockk<MotionEvent>()

    @Test
    fun generatorThrows_touchStillDispatched() {
        val callback = mockk<Callback>()
        val window = mockk<Window>()
        val application = mockk<Application>()
        val activity = mockk<Activity>()

        every { callback.dispatchTouchEvent(event) } returns true
        every { window.callback } returns callback
        every { window.callback = any() } returns Unit
        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit
        val consumer =
            object : TouchEventConsumer {
                override fun consumeEvent(motionEvent: MotionEvent?) = throw IllegalArgumentException("boom")
            }
        WindowCallbackWrapper.registerConsumer(window, "crash-key", consumer)

        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }
        assertThat(wrapperCapturingSlot.captured.dispatchTouchEvent(event)).isTrue()
        verify(exactly = 1) { callback.dispatchTouchEvent(event) }
    }

    @Test
    fun appCallbackExceptionIsNotSwallowed() {
        val callback = mockk<Callback>()
        val window = mockk<Window>()
        val application = mockk<Application>()
        val activity = mockk<Activity>()

        every { callback.dispatchTouchEvent(event) } returns true
        every { window.callback } returns callback
        every { window.callback = any() } returns Unit
        every { activity.window } returns window
        every { application.registerActivityLifecycleCallbacks(any()) } returns Unit
        every { callback.dispatchTouchEvent(event) } throws IllegalStateException("app bug")

        val wrapperCapturingSlot = slot<WindowCallbackWrapper>()
        val consumer =
            object : TouchEventConsumer {
                override fun consumeEvent(motionEvent: MotionEvent?) {
                }
            }
        WindowCallbackWrapper.registerConsumer(window, "bug-key", consumer)
        verify {
            window.callback = capture(wrapperCapturingSlot)
        }

        assertThatThrownBy { wrapperCapturingSlot.captured.dispatchTouchEvent(event) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("app bug")
    }
}
