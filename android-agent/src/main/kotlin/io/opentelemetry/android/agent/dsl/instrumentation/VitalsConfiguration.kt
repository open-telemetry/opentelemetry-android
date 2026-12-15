/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl.instrumentation

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.dsl.OpenTelemetryDslMarker
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.vitals.VitalsInstrumentation

private const val NAME = "vitals"

/**
 * Type-safe config DSL that controls the app CPU and memory readings. Off by default. Once
 * enabled, the readings are stamped on every span and log record.
 */
@Incubating
@OpenTelemetryDslMarker
class VitalsConfiguration internal constructor(
    private val config: OtelRumConfig,
) : CanBeEnabledAndDisabled {
    private var enabled = false

    override fun enabled(enabled: Boolean) {
        this.enabled = enabled
        if (enabled) config.allowInstrumentation(NAME) else config.suppressInstrumentation(NAME)
    }

    internal fun createInstrumentation(): VitalsInstrumentation? {
        if (!enabled || config.isSuppressed(NAME)) return null
        return VitalsInstrumentation()
    }
}
