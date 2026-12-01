/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent

import android.app.Application
import android.content.Context
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.RumBuilder
import io.opentelemetry.android.agent.connectivity.HttpEndpointConnectivity
import io.opentelemetry.android.agent.dsl.OpenTelemetryConfiguration
import io.opentelemetry.android.agent.session.SessionConfig
import io.opentelemetry.android.agent.session.SessionIdTimeoutHandler
import io.opentelemetry.android.agent.session.SessionManager
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.export.FilteringSpanExporter
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader
import io.opentelemetry.android.internal.services.Services
import io.opentelemetry.android.internal.services.applifecycle.AppLifecycle
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.contrib.interceptor.InterceptableLogRecordExporter
import io.opentelemetry.sdk.logs.export.LogRecordExporter

@OptIn(Incubating::class)
object OpenTelemetryRumInitializer {
    /**
     * Opinionated [io.opentelemetry.android.OpenTelemetryRum] initialization.
     *
     * @param context Your android app's application context. This should be from your Application
     * subclass or an appropriate context that allows retrieving the application context. If you
     * supply an inappropriate context (e.g. from attachBaseContext) then instrumentation relying
     * on activity lifecycle callbacks will not function correctly.
     * @param configuration Type-safe config DSL that controls how OpenTelemetry
     * should behave.
     */
    @JvmStatic
    @Suppress("CyclomaticComplexMethod") // Detekt counts the exporter DSL's with call toward the complexity limit.
    fun initialize(
        context: Context,
        configuration: (OpenTelemetryConfiguration.() -> Unit) = {},
    ): OpenTelemetryRum {
        // ensure we're using the Application Context to prevent potential leaks.
        // if context.applicationContext is null (e.g. called from within attachBaseContext),
        // fallback to the supplied context.
        val ctx =
            when (context) {
                is Application -> context
                else -> context.applicationContext ?: context
            }

        val rumConfig = OtelRumConfig()
        var manager: SessionManager? = null
        return RumBuilder
            .builder(ctx, rumConfig)
            .apply {
                val cfg = createConfiguration(rumConfig, instrumentationLoader, configuration)
                cfg.diskBufferingConfig.applyToRumConfig()

                val sessionProvider =
                    cfg.sessionConfig.sessionProvider ?: createSessionProvider(Services.get(ctx).appLifecycle, cfg).also { manager = it }
                setSessionProvider(sessionProvider)
                setResource(cfg.resourceProvider(ctx))
                setClock(cfg.clock)

                if (cfg.propagators.isNotEmpty()) {
                    registerPropagatorCustomizer { existing ->
                        TextMapPropagator.composite(listOf(existing) + cfg.propagators)
                    }
                }

                if (rumConfig.tracingEnabled) {
                    cfg.samplerConfig.traceSamplerFactory?.let { factory ->
                        // Resolve user configuration before build starts any SDK workers.
                        val sampler = requireNotNull(factory(sessionProvider)) { "Trace sampler factory returned null" }
                        registerTracerProviderCustomizer { builder, _ -> builder.setSampler(sampler) }
                    }
                    registerSpanExporterCustomizer {
                        OtlpExporterFactory.createHttpSpanExporter(cfg.exportConfig.spansEndpoint())
                    }
                    HttpSpanHostFilter
                        .create(cfg.instrumentations.httpTelemetry.recordSpanForHost())
                        ?.let { hostFilter ->
                            registerSpanExporterCustomizer { exporter ->
                                FilteringSpanExporter.with(exporter) {
                                    rejecting { span -> hostFilter.rejects(span) }
                                }
                            }
                        }
                }
                if (rumConfig.loggingEnabled) {
                    registerLogRecordExporterCustomizer {
                        createLogExporter(cfg.exportConfig.logsEndpoint(), cfg.instrumentations.httpTelemetry.recordWebsocketEventForHost())
                    }
                }
                if (rumConfig.metricsEnabled) {
                    registerMetricExporterCustomizer {
                        OtlpExporterFactory.createHttpMetricExporter(cfg.exportConfig.metricsEndpoint())
                    }
                }
            }.build()
            .let { IncubatingOpenTelemetryRumImpl(it, manager) }
    }

    private fun createLogExporter(
        endpoint: HttpEndpointConnectivity,
        recordWebsocketEventForHost: ((String) -> Boolean)?,
    ): LogRecordExporter {
        val exporter = OtlpExporterFactory.createHttpLogExporter(endpoint)
        val hostFilter = WebsocketEventHostFilter.create(recordWebsocketEventForHost) ?: return exporter
        return InterceptableLogRecordExporter(exporter) { record ->
            if (hostFilter.rejects(record)) null else record
        }
    }

    private fun createConfiguration(
        rumConfig: OtelRumConfig,
        instrumentationLoader: AndroidInstrumentationLoader,
        configuration: OpenTelemetryConfiguration.() -> Unit,
    ): OpenTelemetryConfiguration =
        OpenTelemetryConfiguration(
            rumConfig = rumConfig,
            instrumentationLoader = instrumentationLoader,
        ).also(configuration).also { it.validateExportConfiguration() }

    private fun createSessionProvider(
        appLifecycle: AppLifecycle,
        cfg: OpenTelemetryConfiguration,
    ): SessionManager {
        val sessionConfig =
            SessionConfig(
                cfg.sessionConfig.backgroundInactivityTimeout,
                cfg.sessionConfig.maxLifetime,
            )
        val clock = cfg.clock
        val timeoutHandler = SessionIdTimeoutHandler(sessionConfig, clock)
        appLifecycle.registerListener(timeoutHandler)
        val sessionManager = SessionManager.create(timeoutHandler, sessionConfig, clock, cfg.sessionConfig.sessionStorage)
        cfg.sessionConfig.getObservers().forEach { sessionManager.addObserver(it) }
        return sessionManager
    }
}
