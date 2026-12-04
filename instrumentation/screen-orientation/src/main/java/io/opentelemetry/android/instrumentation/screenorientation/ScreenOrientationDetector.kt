/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.screenorientation

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import android.content.res.Configuration.ORIENTATION_PORTRAIT
import io.opentelemetry.android.semconv.ScreenAttributes.ScreenOrientationValues
import io.opentelemetry.android.semconv.events.DeviceScreenOrientationEvent
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.logging.Logger

/**
 * Detects and logs screen orientation changes in the Android application.
 *
 * This detector registers as a [ComponentCallbacks] to listen for configuration changes
 * related to screen orientation (portrait, landscape). When a change occurs, it emits
 * a log event via the provided [Logger].
 *
 * @param applicationContext The application context used to access configuration changes.
 * @param logger The [Logger] instance used to record orientation change events.
 */
@OptIn(ExperimentalApi::class)
internal class ScreenOrientationDetector(
    applicationContext: Context,
    private val logger: Logger,
) : ComponentCallbacks {
    private var currentOrientation: Int = applicationContext.resources.configuration.orientation

    private fun emitLog(orientation: String) {
        DeviceScreenOrientationEvent(screenOrientation = orientation).emit(logger)
    }

    private val Int.name: String
        get() {
            return when (this) {
                ORIENTATION_LANDSCAPE -> ScreenOrientationValues.LANDSCAPE.value
                ORIENTATION_PORTRAIT -> ScreenOrientationValues.PORTRAIT.value
                else -> ScreenOrientationValues.UNDEFINED.value
            }
        }

    override fun onConfigurationChanged(config: Configuration) {
        if (config.orientation != currentOrientation) {
            currentOrientation = config.orientation
            emitLog(config.orientation.name)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        // no op
    }
}
