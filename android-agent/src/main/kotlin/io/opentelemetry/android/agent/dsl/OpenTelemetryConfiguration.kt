/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import android.content.Context
import io.opentelemetry.android.AndroidResource
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.OtelAndroidClock
import io.opentelemetry.android.agent.OtlpTransport
import io.opentelemetry.android.agent.ResolvedExportConfiguration
import io.opentelemetry.android.agent.connectivity.EndpointConnectivity
import io.opentelemetry.android.agent.dsl.instrumentation.InstrumentationConfiguration
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.resources.Resource
import io.opentelemetry.sdk.resources.ResourceBuilder

/**
 * Type-safe config DSL that controls how OpenTelemetry should behave.
 */
@OptIn(Incubating::class)
@OpenTelemetryDslMarker
class OpenTelemetryConfiguration internal constructor(
    internal val rumConfig: OtelRumConfig = OtelRumConfig(),
    internal val diskBufferingConfig: DiskBufferingConfigurationSpec = DiskBufferingConfigurationSpec(rumConfig),
    /**
     * Configures the [Clock] used for capturing telemetry.
     */
    var clock: Clock = OtelAndroidClock(),
    instrumentationLoader: AndroidInstrumentationLoader,
) {
    private sealed interface ExportSelection {
        data object DefaultHttp : ExportSelection

        data class Http(
            val config: HttpExportConfiguration,
        ) : ExportSelection

        data class Grpc(
            val config: GrpcExportConfiguration,
        ) : ExportSelection
    }

    private var exportSelection: ExportSelection = ExportSelection.DefaultHttp

    internal val sessionConfig = SessionConfiguration(rumConfig, instrumentationLoader)
    internal val samplerConfig = SamplerConfiguration()
    internal val instrumentations = InstrumentationConfiguration(rumConfig, instrumentationLoader)

    internal val semanticConventions = SemanticConventionsConfiguration()
    internal var baseResourceProvider: (Context) -> Resource = { ctx ->
        AndroidResource.createDefault(ctx)
    }
    internal var resourceAction: ResourceBuilder.() -> Unit = {}
    internal val propagators = mutableListOf<TextMapPropagator>()
    internal var resourceProvider: (Context) -> Resource = { ctx ->
        baseResourceProvider(ctx)
            .toBuilder()
            .apply(resourceAction)
            .build()
    }

    /**
     * Disable tracing in the SDK by providing no-op implementations that don't incur overhead even if instrumentation creates spans
     */
    fun disableTracing() {
        rumConfig.setTracingDisabled()
    }

    /**
     * Disable logging and events in the SDK by providing no-op implementations that don't incur overhead even if instrumentation emits logs
     */
    fun disableLogging() {
        rumConfig.setLoggingDisabled()
    }

    /**
     * Disable metrics in the SDK by providing no-op implementations that don't incur overhead even if instrumentation records metrics
     */
    fun disableMetrics() {
        rumConfig.setMetricsDisabled()
    }

    /**
     * Configures how OpenTelemetry should export telemetry over HTTP (the default transport).
     * Cannot be combined with [grpcExport].
     */
    fun httpExport(action: HttpExportConfiguration.() -> Unit) {
        val config =
            selectExportConfiguration(
                current = { if (it is ExportSelection.Http) it.config else null },
                create = ::HttpExportConfiguration,
                select = ExportSelection::Http,
            )
        config.action()
    }

    /**
     * Selects OTLP over gRPC for all enabled signals. Cannot be combined with [httpExport].
     * Repeated calls update the same configuration.
     */
    @Incubating
    fun grpcExport(action: GrpcExportConfiguration.() -> Unit) {
        val config =
            selectExportConfiguration(
                current = { if (it is ExportSelection.Grpc) it.config else null },
                create = ::GrpcExportConfiguration,
                select = ExportSelection::Grpc,
            )
        config.action()
    }

    private fun <T : Any> selectExportConfiguration(
        current: (ExportSelection) -> T?,
        create: () -> T,
        select: (T) -> ExportSelection,
    ): T {
        current(exportSelection)?.let { return it }
        require(exportSelection == ExportSelection.DefaultHttp) { "httpExport and grpcExport cannot be combined" }
        return create().also { exportSelection = select(it) }
    }

    internal fun resolveExportConfiguration(): ResolvedExportConfiguration =
        when (val selection = exportSelection) {
            ExportSelection.DefaultHttp, is ExportSelection.Http -> {
                val config = if (selection is ExportSelection.Http) selection.config else HttpExportConfiguration()
                if (rumConfig.tracingEnabled || rumConfig.loggingEnabled || rumConfig.metricsEnabled) config.validate()
                resolveEndpoints(
                    OtlpTransport.HTTP,
                    config.spansEndpoint(),
                    config.logsEndpoint(),
                    config.metricsEndpoint(),
                    config.spansEndpointUrl(),
                    config.logsEndpointUrl(),
                    config.metricsEndpointUrl(),
                )
            }

            is ExportSelection.Grpc -> {
                val config = selection.config
                if (rumConfig.tracingEnabled || rumConfig.loggingEnabled || rumConfig.metricsEnabled) config.validate()
                resolveEndpoints(
                    OtlpTransport.GRPC,
                    config.spansEndpoint(),
                    config.logsEndpoint(),
                    config.metricsEndpoint(),
                    config.spansEndpointUrl(),
                    config.logsEndpointUrl(),
                    config.metricsEndpointUrl(),
                )
            }
        }

    private fun resolveEndpoints(
        transport: OtlpTransport,
        spans: EndpointConnectivity,
        logs: EndpointConnectivity,
        metrics: EndpointConnectivity,
        spansUrl: String,
        logsUrl: String,
        metricsUrl: String,
    ): ResolvedExportConfiguration {
        listOf(
            Triple(rumConfig.tracingEnabled, spansUrl, spans),
            Triple(rumConfig.loggingEnabled, logsUrl, logs),
            Triple(rumConfig.metricsEnabled, metricsUrl, metrics),
        ).forEach { (enabled, configuredUrl, endpoint) ->
            if (enabled && (transport == OtlpTransport.GRPC || configuredUrl.isNotBlank())) {
                EndpointUrlValidator.validate(transport, endpoint.getUrl())
            }
        }
        return ResolvedExportConfiguration(transport, spans, logs, metrics)
    }

    /**
     * Disables global screen attribute processors from automatically attaching `app.screen.name`
     * to spans and logs. Note that specific instrumentations (such as activity and fragment
     * lifecycle tracking) may still set `app.screen.name` on their own spans.
     */
    fun disableScreenAttributes() {
        rumConfig.disableScreenAttributes()
    }

    /**
     * Disables the global span and log appenders from automatically attaching the `session.id`
     * attribute. Note that session lifecycle events, native crash reports, and the
     * `SessionIdRatioBasedSampler` will still include `session.id`.
     */
    fun disableSessionId() {
        sessionConfig.includeSessionId = false
    }

    /**
     * Configures individual instrumentations.
     */
    fun instrumentations(action: InstrumentationConfiguration.() -> Unit) {
        instrumentations.action()
    }

    /**
     * Configures semantic conventions.
     */
    fun semanticConventions(action: SemanticConventionsConfiguration.() -> Unit) {
        semanticConventions.action()
    }

    /**
     * Configures session behavior.
     */
    fun session(action: SessionConfiguration.() -> Unit) {
        sessionConfig.action()
    }

    /** Configures sampling. An empty block leaves the SDK's default sampler unchanged. */
    @Incubating
    fun sampler(action: SamplerConfiguration.() -> Unit) {
        samplerConfig.action()
    }

    /**
     * Configures attributes that are used globally. Use this method
     * if your attributes don't change over time.
     */
    fun globalAttributes(action: () -> Attributes) {
        rumConfig.setGlobalAttributes(action())
    }

    /**
     * Configures attributes that are used globally. Use this method
     * to supply attributes that might change over time.
     */
    fun globalAttributesSupplier(action: () -> (() -> Attributes)) {
        rumConfig.setGlobalAttributes(action())
    }

    /**
     * Configures disk buffering behavior of exported telemetry.
     */
    fun diskBuffering(action: DiskBufferingConfigurationSpec.() -> Unit) {
        diskBufferingConfig.action()
        diskBufferingConfig.applyToRumConfig()
    }

    /**
     * Configures the resource attributes that are used globally by acting on a [ResourceBuilder].
     */
    fun resource(action: ResourceBuilder.() -> Unit) {
        resourceAction = action
    }

    /**
     * Configures the resource that is used globally. This replaces any default resource.
     */
    fun resource(resource: Resource) {
        baseResourceProvider = { resource }
    }

    /**
     * Adds a [TextMapPropagator] to be used in context propagation alongside default propagators.
     *
     * Multiple calls will add additional propagators in order.
     */
    fun addPropagator(propagator: TextMapPropagator) {
        propagators.add(propagator)
    }
}
