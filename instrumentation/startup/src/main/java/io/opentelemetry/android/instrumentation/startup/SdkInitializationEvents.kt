/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.startup

import com.google.auto.service.AutoService
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_ANR_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_CRASH_REPORTER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_JANK_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_NET_MONITOR
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_NET_PROVIDER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_SPAN_EXPORTER
import io.opentelemetry.android.instrumentation.startup.InitializationEventNames.INIT_EVENT_STARTED
import io.opentelemetry.android.internal.initialization.InitializationEvents
import io.opentelemetry.android.semconv.SpanAttributes.SPAN_EXPORTER
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.sdk.trace.export.SpanExporter
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier

@OptIn(ExperimentalApi::class)
@AutoService(InitializationEvents::class)
class SdkInitializationEvents(
    private val clock: Supplier<Instant> = Supplier { Instant.now() },
) : InitializationEvents {
    private val events = ConcurrentLinkedQueue<Event>()
    private val eventLogger = AtomicReference<Logger?>()

    override fun sdkInitializationStarted() {
        addEvent(INIT_EVENT_STARTED)
    }

    override fun recordConfiguration(config: OtelRumConfig) {
        // TODO convert config to AnyValue and add an event for it named INIT_EVENT_CONFIG
    }

    override fun currentNetworkProviderInitialized() {
        addEvent(INIT_EVENT_NET_PROVIDER)
    }

    override fun networkMonitorInitialized() {
        addEvent(INIT_EVENT_NET_MONITOR)
    }

    override fun anrMonitorInitialized() {
        addEvent(INIT_EVENT_ANR_MONITOR)
    }

    override fun slowRenderingDetectorInitialized() {
        addEvent(INIT_EVENT_JANK_MONITOR)
    }

    override fun crashReportingInitialized() {
        addEvent(INIT_EVENT_CRASH_REPORTER)
    }

    override fun spanExporterInitialized(spanExporter: SpanExporter) {
        val exporterName = spanExporter.toString()
        addEvent(INIT_EVENT_SPAN_EXPORTER) {
            setStringAttribute(SPAN_EXPORTER, exporterName)
        }
    }

    internal fun finish(openTelemetry: OpenTelemetry) {
        val logger = openTelemetry.loggerProvider.getLogger("otel.initialization.events")
        eventLogger.set(logger)
        logger.emitInitEvents()
    }

    private fun Logger.emitInitEvents() {
        do {
            events.poll()?.emit(this)
        } while (events.isNotEmpty())
    }

    private fun Event.emit(logger: Logger) {
        logger.emit(
            eventName = name,
            timestamp = TimeUnit.SECONDS.toNanos(timestamp.epochSecond) + timestamp.nano,
            attributes = attributes,
        )
    }

    /**
     * Add an init event with the given name and attributes. A log will be recorded synchronously if the logger has already been
     * initialized (when [finish] is called), or it will be queued up for emission later when [finish] actually gets called.
     */
    private fun addEvent(
        name: String,
        attr: (AttributesMutator.() -> Unit)? = null,
    ) {
        events.add(Event(clock.get(), name, attr))
        eventLogger.get()?.emitInitEvents()
    }

    private data class Event(
        val timestamp: Instant,
        val name: String,
        val attributes: (AttributesMutator.() -> Unit)?,
    )
}
