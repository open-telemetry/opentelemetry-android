/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.applifecycle

import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.opentelemetry.android.common.RumConstants
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList

/**
 * This class is internal and not for public use. Its APIs are unstable and can change at any time.
 */
class ApplicationStateWatcher :
    DefaultLifecycleObserver,
    Closeable {
    private val applicationStateListeners: MutableList<ApplicationStateListener> =
        CopyOnWriteArrayList()

    override fun onStart(owner: LifecycleOwner) {
        notifyListeners { it.onApplicationForegrounded() }
    }

    override fun onStop(owner: LifecycleOwner) {
        notifyListeners { it.onApplicationBackgrounded() }
    }

    private inline fun notifyListeners(action: (ApplicationStateListener) -> Unit) {
        for (listener in applicationStateListeners) {
            try {
                action(listener)
            } catch (e: Exception) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Application state listener '${listener.javaClass.name}' failed", e)
            }
        }
    }

    fun registerListener(listener: ApplicationStateListener) {
        applicationStateListeners.add(listener)
    }

    fun unregisterListener(listener: ApplicationStateListener) {
        applicationStateListeners.remove(listener)
    }

    override fun close() {
        applicationStateListeners.clear()
    }
}
