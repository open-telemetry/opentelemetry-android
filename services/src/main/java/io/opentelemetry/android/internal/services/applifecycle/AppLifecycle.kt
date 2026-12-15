/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.applifecycle

import androidx.lifecycle.ProcessLifecycleOwner
import io.opentelemetry.android.internal.services.Service

/**
 * This class is internal and not for public use. Its APIs are unstable and can change at any time.
 */
interface AppLifecycle : Service {
    fun registerListener(listener: ApplicationStateListener)

    fun unregisterListener(listener: ApplicationStateListener)

    companion object {
        private var instance: AppLifecycle? = null

        @JvmStatic
        fun get(): AppLifecycle =
            synchronized(this) {
                instance
                    ?: AppLifecycleImpl(ApplicationStateWatcher(), ProcessLifecycleOwner.get().lifecycle)
                        .also { instance = it }
            }

        /**
         * Closes the shared instance, if one was created, so that the next [get] creates a new one.
         */
        @JvmStatic
        fun reset() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
