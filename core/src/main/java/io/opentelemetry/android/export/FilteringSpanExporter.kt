/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.export

import io.opentelemetry.sdk.trace.export.SpanExporter

/** An exporter that will filter (not export) spans that fail a predicate.  */
object FilteringSpanExporter {
    /**
     * To migrate, move the filter calls into the [with] configuration block.
     *
     * ```kotlin
     * FilteringSpanExporter.with(delegate) {
     *     rejectSpansNamed("healthcheck")
     * }
     * ```
     */
    @JvmStatic
    @Deprecated("Use FilteringSpanExporter.with to configure the exporter. This method will be removed in 1.11.0.")
    @Suppress("DEPRECATION")
    fun builder(delegate: SpanExporter): FilteringSpanExporterBuilder = FilteringSpanExporterBuilder(delegate)

    /**
     * Configures span filters using [FilteringSpanExporterConfiguration] and returns the exporter.
     *
     * @since 1.10.0
     */
    @JvmStatic
    fun with(
        delegate: SpanExporter,
        build: FilteringSpanExporterConfiguration.() -> Unit,
    ): SpanExporter = FilteringSpanExporterConfiguration(delegate).apply(build).build()
}
