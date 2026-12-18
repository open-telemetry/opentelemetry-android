/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.common

import android.os.Build.VERSION_CODES
import android.util.Log
import android.view.ActionMode
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.SearchEvent
import android.view.Window
import android.view.Window.Callback
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import io.opentelemetry.android.common.RumConstants
import java.util.WeakHashMap

class WindowCallbackWrapper private constructor(
    private val callback: Callback,
) : Callback by callback {
    private val callbackMap = LinkedHashMap<String, TouchEventConsumer>()

    /**
     * If this callback is not the outermost wrapper for the window,
     * then it needs to know whether it was already wrapping the window or not
     */
    private var isInHierarchyForWindow = false

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
        val consumers = callbackMap.values.toList()
        for (touchConsumer in consumers) {
            try {
                touchConsumer.consumeEvent(event)
            } catch (e: Exception) {
                // click tracking must never break touch dispatch for the host app
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to generate click event", e)
            }
        }
        return callback.dispatchTouchEvent(event)
    }

    @RequiresApi(api = VERSION_CODES.O)
    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        callback.onPointerCaptureChanged(hasCapture)
    }

    @RequiresApi(api = VERSION_CODES.N)
    override fun onProvideKeyboardShortcuts(
        data: List<KeyboardShortcutGroup?>?,
        menu: Menu?,
        deviceId: Int,
    ) {
        callback.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    override fun onSearchRequested(searchEvent: SearchEvent?): Boolean = callback.onSearchRequested(searchEvent)

    override fun onWindowStartingActionMode(
        callback: ActionMode.Callback?,
        type: Int,
    ): ActionMode? = this.callback.onWindowStartingActionMode(callback, type)

    fun unwrap(): Callback = callback

    fun isOwnedBy(consumer: TouchEventConsumer): Boolean = consumer in callbackMap.values

    @VisibleForTesting
    internal fun keys(): List<String> = callbackMap.keys.toList()

    companion object {
        private val windowMap = WeakHashMap<Window, WindowCallbackWrapper>()

        @JvmStatic
        fun registerConsumer(
            window: Window,
            key: String,
            consumer: TouchEventConsumer,
        ) {
            if (windowMap[window] == null) {
                windowMap[window] = WindowCallbackWrapper(window.callback)
                window.callback = windowMap[window]!!
                windowMap[window]!!.isInHierarchyForWindow = true
            } else {
                if (!windowMap[window]!!.isInHierarchyForWindow) {
                    window.callback = WindowCallbackWrapper(window.callback)
                    windowMap[window]!!.isInHierarchyForWindow = true
                }
            }
            val wrapper = windowMap[window]!!
            val callbackMap = wrapper.callbackMap
            if (callbackMap[key] != null) {
                callbackMap.remove(key)
            }
            callbackMap[key] = consumer
        }

        @JvmStatic
        fun unregisterConsumer(
            window: Window,
            key: String,
        ) {
            val wrapper = windowMap[window] ?: return
            wrapper.callbackMap.remove(key)
            if (wrapper.callbackMap.isEmpty() && window.callback is WindowCallbackWrapper) {
                window.callback = wrapper.unwrap()
                windowMap.remove(window)
                wrapper.isInHierarchyForWindow = false
            }
        }
    }
}

interface TouchEventConsumer {
    fun consumeEvent(motionEvent: MotionEvent?)
}
