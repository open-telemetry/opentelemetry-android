/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

/**
 * Experimental RUM operations that may change or be removed.
 *
 * Instances returned by [io.opentelemetry.android.agent.OpenTelemetryRumInitializer.initialize]
 * implement this interface. Use a safe cast (`as?`) with other [OpenTelemetryRum] instances.
 * Core builder results and instrumentation callback arguments do not implement this interface;
 * the initializer returns a wrapper, not the same instance passed to instrumentation callbacks.
 */
@Incubating
@Deprecated(
    "startNewSession() is now part of OpenTelemetryRum.",
    ReplaceWith("OpenTelemetryRum", "io.opentelemetry.android.OpenTelemetryRum"),
)
interface IncubatingOpenTelemetryRum : OpenTelemetryRum
