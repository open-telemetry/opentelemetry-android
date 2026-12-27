/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.screenorientation

import android.content.Context
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.openTelemetryKotlin
import io.opentelemetry.kotlin.ExperimentalApi

/**
 * An Android instrumentation module that installs and manages [ScreenOrientationDetector].
 */
@OptIn(ExperimentalApi::class)
@AutoService(AndroidInstrumentation::class)
class ScreenOrientationInstrumentation : AndroidInstrumentation {
    private var detector: ScreenOrientationDetector? = null

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        if (detector != null) {
            return
        }
        val logger =
            openTelemetryRum.openTelemetryKotlin
                .loggerProvider
                .getLogger("io.opentelemetry.$name")
        val applicationContext = context.applicationContext
        detector = ScreenOrientationDetector(applicationContext, logger)
        applicationContext.registerComponentCallbacks(detector)
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val currentDetector = detector ?: return
        context.applicationContext.unregisterComponentCallbacks(currentDetector)
        detector = null
    }

    override val name: String = "screen_orientation"
}
