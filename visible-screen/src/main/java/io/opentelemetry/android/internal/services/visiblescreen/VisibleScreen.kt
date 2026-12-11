/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.visiblescreen

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.io.Closeable

/**
 * Provides the name of the "screen" that is currently visible to the user, and the one that was
 * previously visible.
 *
 * A single process-wide instance is shared by the SDK and its instrumentations so that they all
 * agree on which screen is visible. Obtain it via [VisibleScreen.get].
 *
 * This class is internal and not for public use. Its APIs are unstable and can change at any time.
 */
interface VisibleScreen {
    val previouslyVisibleScreen: String?
    val currentlyVisibleScreen: String

    companion object {
        private var instance: VisibleScreen? = null

        /**
         * Returns the shared [VisibleScreen], creating it and registering its lifecycle callbacks
         * on first use.
         */
        @JvmStatic
        fun get(context: Context): VisibleScreen =
            synchronized(this) {
                instance ?: VisibleScreenTrackerImpl(context).also { instance = it }
            }

        /**
         * Unregisters the shared instance's lifecycle callbacks and discards it. A subsequent
         * [get] creates a fresh instance.
         */
        @JvmStatic
        fun close() {
            synchronized(this) {
                (instance as? Closeable)?.close()
                instance = null
            }
        }

        @JvmStatic
        @VisibleForTesting
        fun set(visibleScreen: VisibleScreen?) {
            synchronized(this) {
                instance = visibleScreen
            }
        }
    }
}
