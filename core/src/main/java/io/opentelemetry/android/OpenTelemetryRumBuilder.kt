/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:Suppress("DEPRECATION") // required to suppress reference of AsyncTask thread pool

package io.opentelemetry.android

import android.content.Context
import android.os.AsyncTask
import android.util.Log
import io.opentelemetry.android.AndroidResource.createDefault
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.export.BufferDelegatingLogExporter
import io.opentelemetry.android.export.BufferDelegatingMetricExporter
import io.opentelemetry.android.export.BufferDelegatingSpanExporter
import io.opentelemetry.android.features.diskbuffering.DiskBufferingConfig
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter.Companion.set
import io.opentelemetry.android.features.diskbuffering.scheduler.DiskBufferingEnablement
import io.opentelemetry.android.features.diskbuffering.scheduler.ScheduleEnablement
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoaderImpl
import io.opentelemetry.android.internal.features.persistence.DiskManager
import io.opentelemetry.android.internal.initialization.InitializationEvents
import io.opentelemetry.android.internal.processors.FilteringLogRecordProcessor
import io.opentelemetry.android.internal.processors.GlobalAttributesLogRecordAppender
import io.opentelemetry.android.internal.processors.ScreenAttributesLogRecordProcessor
import io.opentelemetry.android.internal.processors.SessionIdLogRecordAppender
import io.opentelemetry.android.internal.services.Services
import io.opentelemetry.android.internal.services.network.NetworkAttributesLogRecordAppender
import io.opentelemetry.android.internal.services.network.NetworkAttributesSpanAppender
import io.opentelemetry.android.internal.services.network.NetworkProviderHolder
import io.opentelemetry.android.internal.services.periodic.PeriodicTaskScheduler
import io.opentelemetry.android.internal.services.periodic.PeriodicTaskSchedulerImpl
import io.opentelemetry.android.internal.services.storage.CacheStorage
import io.opentelemetry.android.internal.services.storage.CacheStorageImpl
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.propagation.ContextPropagators
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.context.propagation.TextMapPropagator.composite
import io.opentelemetry.contrib.disk.buffering.exporters.LogRecordToDiskExporter
import io.opentelemetry.contrib.disk.buffering.exporters.MetricToDiskExporter
import io.opentelemetry.contrib.disk.buffering.exporters.SpanToDiskExporter
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileLogRecordStorage
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileMetricStorage
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileSpanStorage
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileStorageConfiguration
import io.opentelemetry.exporter.logging.LoggingMetricExporter
import io.opentelemetry.exporter.logging.LoggingSpanExporter
import io.opentelemetry.exporter.logging.SystemOutLogRecordExporter
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.SdkLoggerProviderBuilder
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.metrics.SdkMeterProviderBuilder
import io.opentelemetry.sdk.metrics.export.MetricExporter
import io.opentelemetry.sdk.metrics.export.MetricReader
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader
import io.opentelemetry.sdk.resources.Resource
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor
import io.opentelemetry.sdk.trace.export.SpanExporter
import io.opentelemetry.sdk.trace.samplers.Sampler
import java.io.File
import java.io.IOException
import java.util.function.BiFunction
import java.util.function.Function
import kotlin.time.Duration.Companion.milliseconds

internal typealias TracerProviderCustomizer = (SdkTracerProviderBuilder, Context) -> SdkTracerProviderBuilder
internal typealias MeterProviderCustomizer = (SdkMeterProviderBuilder, Context) -> SdkMeterProviderBuilder
internal typealias LoggerProviderCustomizer = (SdkLoggerProviderBuilder, Context) -> SdkLoggerProviderBuilder

/**
 * A builder of [OpenTelemetryRum]. It enabled configuring the OpenTelemetry SDK and disabling
 * built-in Android instrumentations.
 *
 *
 * This class is internal and is hence not for public use. Its APIs are unstable and can change
 * at any time.
 */
class OpenTelemetryRumBuilder internal constructor(
    private val context: Context,
    private val config: OtelRumConfig,
) {
    companion object {
        /**
         * Creates a new [OpenTelemetryRumBuilder] instance using the values from the supplied
         * [OtelRumConfig].
         */
        fun create(
            context: Context,
            config: OtelRumConfig,
        ): OpenTelemetryRumBuilder = OpenTelemetryRumBuilder(context, config)
    }

    private var clock: Clock = OtelAndroidClock()
    private val tracerProviderCustomizers: MutableList<TracerProviderCustomizer> =
        mutableListOf()
    private val meterProviderCustomizers: MutableList<MeterProviderCustomizer> =
        mutableListOf()
    private val loggerProviderCustomizers: MutableList<LoggerProviderCustomizer> =
        mutableListOf()
    private val instrumentations: MutableList<AndroidInstrumentation> =
        mutableListOf()

    private class InstrumentationProcessors(
        val instrumentation: AndroidInstrumentation,
        val spanProcessor: SpanProcessor?,
        val logRecordProcessor: LogRecordProcessor?,
    )

    private val instrumentationProcessors = mutableListOf<InstrumentationProcessors>()

    val instrumentationLoader: AndroidInstrumentationLoader = AndroidInstrumentationLoaderImpl()

    private val otelReadyListeners: MutableList<(OpenTelemetry) -> Unit> = mutableListOf()

    private var spanExporterCustomizer: (SpanExporter) -> SpanExporter = { it }
    private var metricExporterCustomizer: (MetricExporter) -> MetricExporter = { it }
    private var logRecordExporterCustomizer: (LogRecordExporter) -> LogRecordExporter = { it }
    private var propagatorCustomizer: (TextMapPropagator) -> TextMapPropagator = { it }

    private var resource: Resource = createDefault(context)
    private var exportScheduleEnablement: ScheduleEnablement? = null
    private var sessionProvider: SessionProvider = SessionProvider.getNoop()

    // Filters only the owned batch processor; custom processors keep their existing behavior.
    internal var logRecordFilter: ((ReadWriteLogRecord) -> Boolean)? = null
    private var cacheStorageOverride: CacheStorage? = null
    private var periodicTaskSchedulerOverride: PeriodicTaskScheduler? = null

    /**
     * Assign a [Resource] to be attached to all telemetry emitted by the [OpenTelemetryRum]
     * created by this builder. This replaces any existing resource.
     */
    fun setResource(resource: Resource): OpenTelemetryRumBuilder {
        this.resource = resource
        return this
    }

    /**
     * Merges a new [Resource] with any existing [Resource] in this builder. The
     * resulting [Resource] will be attached to all telemetry emitted by the [OpenTelemetryRum]
     * created by this builder.
     */
    fun mergeResource(resource: Resource): OpenTelemetryRumBuilder {
        this.resource = this.resource.merge(resource)
        return this
    }

    /**
     * Adds a [BiFunction] to invoke the with the [SdkTracerProviderBuilder] to allow
     * customization. The return value of the [BiFunction] will replace the passed-in
     * argument.
     *
     * Multiple calls will execute the customizers in order.
     * Setting a sampler preserves existing span session IDs, including IDs supplied by sampling.
     *
     * Note: calling [SdkTracerProviderBuilder.setResource] inside of your
     * configuration function will cause any resource customizers to be ignored that were configured
     * via [.setResource].
     */
    @Deprecated(
        "Use registerTracerProviderCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerTracerProviderCustomizer(customizer::apply)"),
    )
    fun addTracerProviderCustomizer(
        customizer: BiFunction<SdkTracerProviderBuilder, Context, SdkTracerProviderBuilder>,
    ): OpenTelemetryRumBuilder = registerTracerProviderCustomizer(customizer::apply)

    /**
     * Adds a function to invoke with the [SdkTracerProviderBuilder] and [Context] to allow
     * customization. The return value of the function will replace the passed-in
     * builder.
     *
     * Customizers run in registration order.
     * Setting a sampler preserves existing span session IDs, including IDs supplied by sampling.
     *
     * Calling [SdkTracerProviderBuilder.setResource] inside of your configuration function
     * will cause any resource customizers to be ignored that were configured via [.setResource].
     *
     * @since 1.10.0
     */
    fun registerTracerProviderCustomizer(customizer: TracerProviderCustomizer): OpenTelemetryRumBuilder {
        tracerProviderCustomizers.add(customizer)
        return this
    }

    /**
     * Adds a [BiFunction] to invoke the with the [SdkMeterProviderBuilder] to allow
     * customization. The return value of the [BiFunction] will replace the passed-in
     * argument.
     *
     * Multiple calls will execute the customizers in order.
     *
     * Note: calling [SdkMeterProviderBuilder.setResource] inside of your
     * configuration function will cause any resource customizers to be ignored that were configured
     * via [.setResource].
     */
    @Deprecated(
        "Use registerMeterProviderCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerMeterProviderCustomizer(customizer::apply)"),
    )
    fun addMeterProviderCustomizer(
        customizer: BiFunction<SdkMeterProviderBuilder, Context, SdkMeterProviderBuilder>,
    ): OpenTelemetryRumBuilder = registerMeterProviderCustomizer(customizer::apply)

    /**
     * Adds a function to invoke with the [SdkMeterProviderBuilder] and [Context] to allow
     * customization. The return value of the function will replace the passed-in
     * builder.
     *
     * Customizers run in registration order.
     *
     * Calling [SdkMeterProviderBuilder.setResource] inside of your configuration function
     * will cause any resource customizers to be ignored that were configured via [.setResource].
     *
     * @since 1.10.0
     */
    fun registerMeterProviderCustomizer(customizer: MeterProviderCustomizer): OpenTelemetryRumBuilder {
        meterProviderCustomizers.add(customizer)
        return this
    }

    /**
     * Adds a [BiFunction] to invoke the with the [SdkLoggerProviderBuilder] to allow
     * customization. The return value of the [BiFunction] will replace the passed-in
     * argument.
     *
     * Multiple calls will execute the customizers in order.
     *
     * Note: calling [SdkLoggerProviderBuilder.setResource] inside of your
     * configuration function will cause any resource customizers to be ignored that were configured
     * via [.setResource].
     */
    @Deprecated(
        "Use registerLoggerProviderCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerLoggerProviderCustomizer(customizer::apply)"),
    )
    fun addLoggerProviderCustomizer(
        customizer: BiFunction<SdkLoggerProviderBuilder, Context, SdkLoggerProviderBuilder>,
    ): OpenTelemetryRumBuilder = registerLoggerProviderCustomizer(customizer::apply)

    /**
     * Adds a function to invoke with the [SdkLoggerProviderBuilder] and [Context] to allow
     * customization. The return value of the function will replace the passed-in
     * builder.
     *
     * Customizers run in registration order.
     *
     * Calling [SdkLoggerProviderBuilder.setResource] inside of your configuration function
     * will cause any resource customizers to be ignored that were configured via [.setResource].
     *
     * @since 1.10.0
     */
    fun registerLoggerProviderCustomizer(customizer: LoggerProviderCustomizer): OpenTelemetryRumBuilder {
        loggerProviderCustomizers.add(customizer)
        return this
    }

    /**
     * Adds an instrumentation to be applied as a part of the [.build] method call.
     */
    fun addInstrumentation(instrumentation: AndroidInstrumentation): OpenTelemetryRumBuilder {
        instrumentations.add(instrumentation)
        return this
    }

    /**
     * Registers an instrumentation and its optional processors. They see session and global
     * attributes before adding their own readings. Logs are processed before batching.
     * Suppressing the instrumentation also skips its processors at build time.
     * The caller remains responsible for releasing resources held by skipped processors.
     */
    fun addInstrumentation(
        instrumentation: AndroidInstrumentation,
        spanProcessor: SpanProcessor?,
        logRecordProcessor: LogRecordProcessor?,
    ): OpenTelemetryRumBuilder {
        instrumentationProcessors.add(InstrumentationProcessors(instrumentation, spanProcessor, logRecordProcessor))
        return addInstrumentation(instrumentation)
    }

    /**
     * Adds a [Function] to invoke with the default [TextMapPropagator] to allow
     * customization. The return value of the [BiFunction] will replace the passed-in
     * argument. To add new propagators, use `TextMapPropagator.composite()` with the existing
     * propagator passed to your function.
     *
     * Multiple calls will execute the customizers in order.
     */
    @Deprecated(
        "Use registerPropagatorCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerPropagatorCustomizer(propagatorCustomizer::apply)"),
    )
    fun addPropagatorCustomizer(propagatorCustomizer: Function<in TextMapPropagator, out TextMapPropagator>): OpenTelemetryRumBuilder =
        registerPropagatorCustomizer(propagatorCustomizer::apply)

    /**
     * Registers a function that replaces or extends the current [TextMapPropagator].
     * Customizers run in registration order, starting with the default propagator.
     * Use [TextMapPropagator.composite] to combine the current propagator with additional propagators.
     *
     * @since 1.10.0
     */
    fun registerPropagatorCustomizer(customizer: (TextMapPropagator) -> TextMapPropagator): OpenTelemetryRumBuilder {
        val existing = this.propagatorCustomizer
        this.propagatorCustomizer = {
            customizer(existing(it))
        }
        return this
    }

    /**
     * Adds a [Function] to invoke with the default [SpanExporter] to allow
     * customization. The return value of the [Function] will replace the passed-in argument.
     *
     * Multiple calls will execute the customizers in order.
     */
    @Deprecated(
        "Use registerSpanExporterCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerSpanExporterCustomizer(spanExporterCustomizer::apply)"),
    )
    fun addSpanExporterCustomizer(spanExporterCustomizer: Function<in SpanExporter, out SpanExporter>): OpenTelemetryRumBuilder =
        registerSpanExporterCustomizer(spanExporterCustomizer::apply)

    /**
     * Registers a function that wraps or replaces the current [SpanExporter].
     * Customizers run in registration order, starting with the default exporter.
     *
     * @since 1.10.0
     */
    fun registerSpanExporterCustomizer(customizer: (SpanExporter) -> SpanExporter): OpenTelemetryRumBuilder {
        val existing = this.spanExporterCustomizer
        this.spanExporterCustomizer = {
            customizer(existing(it))
        }
        return this
    }

    /**
     * Adds a [Function] to invoke with the default [MetricExporter] to allow
     * customization. The return value of the [Function] will replace the passed-in argument.
     *
     * Multiple calls will execute the customizers in order.
     */
    @Deprecated(
        "Use registerMetricExporterCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerMetricExporterCustomizer(metricExporterCustomizer::apply)"),
    )
    fun addMetricExporterCustomizer(metricExporterCustomizer: Function<in MetricExporter, out MetricExporter>): OpenTelemetryRumBuilder =
        registerMetricExporterCustomizer(metricExporterCustomizer::apply)

    /**
     * Registers a function that wraps or replaces the current [MetricExporter].
     * Customizers run in registration order, starting with the default exporter.
     *
     * @since 1.10.0
     */
    fun registerMetricExporterCustomizer(customizer: (MetricExporter) -> MetricExporter): OpenTelemetryRumBuilder {
        val existing = this.metricExporterCustomizer
        this.metricExporterCustomizer = {
            customizer(existing(it))
        }
        return this
    }

    /**
     * Adds a [Function] to invoke with the default [LogRecordExporter] to allow
     * customization. The return value of the [Function] will replace the passed-in argument.
     *
     * Multiple calls will execute the customizers in order.
     */
    @Deprecated(
        "Use registerLogRecordExporterCustomizer. This method will be removed in 1.11.0.",
        ReplaceWith("registerLogRecordExporterCustomizer(logRecordExporterCustomizer::apply)"),
    )
    fun addLogRecordExporterCustomizer(
        logRecordExporterCustomizer: Function<in LogRecordExporter, out LogRecordExporter>,
    ): OpenTelemetryRumBuilder = registerLogRecordExporterCustomizer(logRecordExporterCustomizer::apply)

    /**
     * Registers a function that wraps or replaces the current [LogRecordExporter].
     * Customizers run in registration order, starting with the default exporter.
     *
     * @since 1.10.0
     */
    fun registerLogRecordExporterCustomizer(customizer: (LogRecordExporter) -> LogRecordExporter): OpenTelemetryRumBuilder {
        val existing = this.logRecordExporterCustomizer
        this.logRecordExporterCustomizer = {
            customizer(existing(it))
        }
        return this
    }

    /**
     * Sets a custom [SessionProvider] that controls the session ID.
     */
    fun setSessionProvider(sessionProvider: SessionProvider): OpenTelemetryRumBuilder {
        this.sessionProvider = sessionProvider
        return this
    }

    /**
     * Sets a scheduler that will take care of periodically read data stored in disk and export it.
     * If not specified, the default schedule exporter will be used.
     */
    fun setExportScheduleEnablement(exportScheduleEnablement: ScheduleEnablement): OpenTelemetryRumBuilder {
        this.exportScheduleEnablement = exportScheduleEnablement
        return this
    }

    /**
     * Overrides the default [CacheStorage] used for disk buffering. If not set, a default
     * [CacheStorageImpl] backed by the application's cache dir is used.
     */
    internal fun setCacheStorage(cacheStorage: CacheStorage): OpenTelemetryRumBuilder {
        this.cacheStorageOverride = cacheStorage
        return this
    }

    /**
     * Overrides the default [PeriodicTaskScheduler] used for scheduling background work.
     * If not set, a default [PeriodicTaskSchedulerImpl] is used.
     */
    internal fun setPeriodicTaskScheduler(periodicTaskScheduler: PeriodicTaskScheduler): OpenTelemetryRumBuilder {
        this.periodicTaskSchedulerOverride = periodicTaskScheduler
        return this
    }

    /**
     * Adds a callback to be invoked after the OpenTelemetry instance has been initialized. This can be
     * used to defer some early lifecycle functionality until the OpenTelemetry instance is ready.
     *
     * @param callback - A callback that receives the OpenTelemetry instance.
     * @return this
     */
    fun addOtelReadyListener(callback: (otel: OpenTelemetry) -> Unit): OpenTelemetryRumBuilder {
        otelReadyListeners.add(callback)
        return this
    }

    /**
     * Sets a custom [Clock] implementation.
     */
    fun setClock(clock: Clock): OpenTelemetryRumBuilder {
        this.clock = clock
        return this
    }

    /**
     * Creates a new instance of [OpenTelemetryRum] with the settings of this [OpenTelemetryRum].
     *
     * This method will initialize the OpenTelemetry SDK and install built-in system
     * instrumentations in the passed Android [Context].
     *
     * @return A new [OpenTelemetryRum] instance.
     */
    fun build(): OpenTelemetryRum {
        val services = Services.get(context)
        val cacheStorage: Lazy<CacheStorage> = lazy { cacheStorageOverride ?: CacheStorageImpl(context) }
        val periodicTaskScheduler: Lazy<PeriodicTaskScheduler> =
            lazy { periodicTaskSchedulerOverride ?: PeriodicTaskSchedulerImpl() }
        val initializationEvents =
            if (config.shouldGenerateSdkInitializationEvents()) {
                InitializationEvents.get()
            } else {
                InitializationEvents.set(InitializationEvents.NO_OP)
                InitializationEvents.NO_OP
            }
        applyConfiguration(services, initializationEvents)

        val bufferDelegatingSpanExporter = BufferDelegatingSpanExporter()
        val bufferDelegatingLogExporter = BufferDelegatingLogExporter()
        val bufferDelegatingMetricExporter = BufferDelegatingMetricExporter()

        val sdk =
            OpenTelemetrySdk
                .builder()
                .apply {
                    if (config.tracingEnabled) {
                        setTracerProvider(
                            buildTracerProvider(
                                sessionProvider,
                                context,
                                bufferDelegatingSpanExporter,
                                clock,
                            ),
                        )
                    }

                    if (config.loggingEnabled) {
                        setLoggerProvider(
                            buildLoggerProvider(
                                sessionProvider,
                                context,
                                bufferDelegatingLogExporter,
                                clock,
                            ),
                        )
                    }

                    if (config.metricsEnabled) {
                        setMeterProvider(
                            buildMeterProvider(
                                context,
                                bufferDelegatingMetricExporter,
                                clock,
                            ),
                        )
                    }

                    setPropagators(buildFinalPropagators())
                }.build()

        for (listener in otelReadyListeners) {
            try {
                listener(sdk)
            } catch (e: Exception) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "OpenTelemetry ready listener failed", e)
            }
        }

        val delegate =
            SdkPreconfiguredRumBuilder(context, sdk, sessionProvider, config, clock, instrumentationLoader)
                .setShutdownHook {
                    exportScheduleEnablement?.disable()
                    services.close()
                    NetworkProviderHolder.close()
                    if (cacheStorage.isInitialized()) {
                        cacheStorage.value.close()
                    }
                    if (periodicTaskScheduler.isInitialized()) {
                        periodicTaskScheduler.value.close()
                    }
                }

        // AsyncTask is deprecated but the thread pool is still used all over the Android SDK
        // and it provides a way to get a background thread without having to create a new one.
        AsyncTask.THREAD_POOL_EXECUTOR.execute {
            initializeExporters(
                cacheStorage,
                periodicTaskScheduler,
                initializationEvents,
                bufferDelegatingSpanExporter,
                bufferDelegatingLogExporter,
                bufferDelegatingMetricExporter,
            )
        }
        instrumentations.forEach(delegate::addInstrumentation)
        return delegate.build()
    }

    private fun initializeExporters(
        cacheStorage: Lazy<CacheStorage>,
        periodicTaskScheduler: Lazy<PeriodicTaskScheduler>,
        initializationEvents: InitializationEvents,
        bufferDelegatingSpanExporter: BufferDelegatingSpanExporter,
        bufferedDelegatingLogExporter: BufferDelegatingLogExporter,
        bufferDelegatingMetricExporter: BufferDelegatingMetricExporter,
    ) {
        val diskBufferingConfig = config.getDiskBufferingConfig()
        var spanExporter = if (config.tracingEnabled) buildSpanExporter() else null
        var logsExporter = if (config.loggingEnabled) buildLogsExporter() else null
        var metricExporter = if (config.metricsEnabled) buildMetricExporter() else null
        var signalFromDiskExporter: SignalFromDiskExporter? = null

        val hasAnySignalEnabled = config.tracingEnabled || config.loggingEnabled || config.metricsEnabled
        if (diskBufferingConfig.enabled && hasAnySignalEnabled) {
            val result = initializeDiskBuffering(cacheStorage, diskBufferingConfig, spanExporter, logsExporter, metricExporter)
            spanExporter = result.spanExporter
            logsExporter = result.logsExporter
            metricExporter = result.metricExporter
            signalFromDiskExporter = result.signalFromDiskExporter
        }

        if (spanExporter != null) {
            initializationEvents.spanExporterInitialized(spanExporter)
            bufferDelegatingSpanExporter.setDelegate(spanExporter)
        }

        if (logsExporter != null) {
            bufferedDelegatingLogExporter.setDelegate(logsExporter)
        }

        if (metricExporter != null) {
            bufferDelegatingMetricExporter.setDelegate(metricExporter)
        }

        scheduleDiskTelemetryReader(periodicTaskScheduler, signalFromDiskExporter)
    }

    private fun initializeDiskBuffering(
        cacheStorage: Lazy<CacheStorage>,
        diskBufferingConfig: DiskBufferingConfig,
        initialSpans: SpanExporter?,
        initialLogs: LogRecordExporter?,
        initialMetrics: MetricExporter?,
    ): DiskBufferingResult {
        try {
            val diskManager = DiskManager(cacheStorage.value, diskBufferingConfig)
            val signalsRoot = diskManager.signalsBufferDir
            val fileConfig = createStorageConfiguration(diskManager)

            val spanStorage = if (config.tracingEnabled) FileSpanStorage.create(File(signalsRoot, "spans"), fileConfig) else null
            val logStorage = if (config.loggingEnabled) FileLogRecordStorage.create(File(signalsRoot, "logs"), fileConfig) else null
            val metricStorage = if (config.metricsEnabled) FileMetricStorage.create(File(signalsRoot, "metrics"), fileConfig) else null

            val signalFromDiskExporter =
                if (spanStorage != null || logStorage != null || metricStorage != null) {
                    SignalFromDiskExporter(
                        spanStorage = spanStorage,
                        spanExporter = initialSpans,
                        logStorage = logStorage,
                        logExporter = initialLogs,
                        metricStorage = metricStorage,
                        metricExporter = initialMetrics,
                    )
                } else {
                    null
                }

            return DiskBufferingResult(
                spanExporter = spanStorage?.let { SpanToDiskExporter.builder(it).build() } ?: initialSpans,
                logsExporter = logStorage?.let { LogRecordToDiskExporter.builder(it).build() } ?: initialLogs,
                metricExporter = metricStorage?.let { MetricToDiskExporter.builder(it).build() } ?: initialMetrics,
                signalFromDiskExporter = signalFromDiskExporter,
            )
        } catch (e: Exception) {
            Log.e(RumConstants.OTEL_RUM_LOG_TAG, "Could not initialize disk exporters.", e)
            return DiskBufferingResult(initialSpans, initialLogs, initialMetrics, null)
        }
    }

    private class DiskBufferingResult(
        val spanExporter: SpanExporter?,
        val logsExporter: LogRecordExporter?,
        val metricExporter: MetricExporter?,
        val signalFromDiskExporter: SignalFromDiskExporter?,
    )

    @Throws(IOException::class)
    private fun createStorageConfiguration(diskManager: DiskManager): FileStorageConfiguration {
        val config = this.config.getDiskBufferingConfig()
        return FileStorageConfiguration
            .builder()
            .setMaxFileSize(diskManager.maxCacheFileSize)
            .setMaxFolderSize(diskManager.maxFolderSize)
            .setMaxFileAgeForWriteMillis(config.maxFileAgeForWriteMillis)
            .setMaxFileAgeForReadMillis(config.maxFileAgeForReadMillis)
            .setMinFileAgeForReadMillis(config.minFileAgeForReadMillis)
            .build()
    }

    private fun scheduleDiskTelemetryReader(
        periodicTaskScheduler: Lazy<PeriodicTaskScheduler>,
        signalExporter: SignalFromDiskExporter?,
    ) {
        val handler =
            exportScheduleEnablement ?: signalExporter?.let {
                DiskBufferingEnablement(
                    it,
                    periodicTaskScheduler.value,
                    config.getDiskBufferingConfig().exportPeriodMillis.milliseconds,
                )
            }

        exportScheduleEnablement = handler

        if (signalExporter == null) {
            // Disabling here allows to cancel previously scheduled exports using tools that
            // can run even after the app has been terminated (such as WorkManager).
            // But for in-memory only schedulers, nothing should need to be disabled.
            handler?.disable()
        } else {
            // Not null means that disk buffering is enabled and disk exporters are successfully
            // initialized.
            set(signalExporter)
            handler?.enable()
        }
    }

    /** Leverage the configuration to wire up various instrumentation components.  */
    private fun applyConfiguration(
        services: Services,
        initializationEvents: InitializationEvents,
    ) {
        if (config.shouldGenerateSdkInitializationEvents()) {
            initializationEvents.recordConfiguration(config)
        }
        initializationEvents.sdkInitializationStarted()

        // Global attributes
        if (config.hasGlobalAttributes()) {
            // Add span processor that appends global attributes.
            val appender = GlobalAttributesSpanAppender(config.getGlobalAttributesSupplier())
            registerTracerProviderCustomizer { tracerProviderBuilder: SdkTracerProviderBuilder, _: Context ->
                tracerProviderBuilder.addSpanProcessor(appender)
            }
        }

        // Network specific attributes
        if (config.shouldIncludeNetworkAttributes()) {
            val networkProvider = NetworkProviderHolder.get(context)
            // Add span processor that appends network attributes.
            registerTracerProviderCustomizer { tracerProviderBuilder: SdkTracerProviderBuilder, _: Context ->
                val networkAttributesSpanAppender = NetworkAttributesSpanAppender.create(networkProvider)
                tracerProviderBuilder.addSpanProcessor(networkAttributesSpanAppender)
            }
            // Add log record processor that appends network attributes.
            registerLoggerProviderCustomizer { builder: SdkLoggerProviderBuilder, _: Context ->
                val processor = NetworkAttributesLogRecordAppender(networkProvider)
                builder.addLogRecordProcessor(processor)
            }
            initializationEvents.currentNetworkProviderInitialized()
        }

        // Add processors that append screen attribute(s)
        if (config.shouldIncludeScreenAttributes()) {
            tracerProviderCustomizers.add(0) { builder, _ ->
                builder.addSpanProcessor(
                    ScreenAttributesSpanProcessor(
                        services.visibleScreenTracker,
                    ),
                )
            }
            loggerProviderCustomizers.add(0) { builder, _ ->
                builder.addLogRecordProcessor(
                    ScreenAttributesLogRecordProcessor(
                        services.visibleScreenTracker,
                    ),
                )
            }
        }
    }

    private fun buildTracerProvider(
        sessionProvider: SessionProvider,
        context: Context,
        spanExporter: SpanExporter,
        clock: Clock,
    ): SdkTracerProvider {
        val defaultSampler = Sampler.parentBased(Sampler.alwaysOn())
        var tracerProviderBuilder =
            SdkTracerProvider
                .builder()
                .setResource(resource)
                .setClock(clock)
                .setSampler(defaultSampler)

        val sessionIdAppender =
            if (config.shouldIncludeSessionId()) {
                SessionIdSpanAppender(sessionProvider).also {
                    tracerProviderBuilder.addSpanProcessor(it)
                }
            } else {
                null
            }

        val batchSpanProcessor = BatchSpanProcessor.builder(spanExporter).build()
        tracerProviderBuilder.addSpanProcessor(batchSpanProcessor)

        for (customizer in tracerProviderCustomizers) {
            tracerProviderBuilder = customizer(tracerProviderBuilder, context)
        }
        for (processors in instrumentationProcessors) {
            if (!config.isSuppressed(processors.instrumentation.name)) {
                processors.spanProcessor?.let(tracerProviderBuilder::addSpanProcessor)
            }
        }
        return tracerProviderBuilder.build().also {
            // Configure before publishing the provider, after all sampler customizers have run.
            sessionIdAppender?.preserveExistingSessionId = it.sampler !== defaultSampler
        }
    }

    private fun buildLoggerProvider(
        sessionProvider: SessionProvider,
        context: Context,
        logsExporter: LogRecordExporter,
        clock: Clock,
    ): SdkLoggerProvider {
        var loggerProviderBuilder =
            SdkLoggerProvider
                .builder()
                .setResource(resource)
                .setClock(clock)

        if (config.shouldIncludeSessionId()) {
            loggerProviderBuilder.addLogRecordProcessor(SessionIdLogRecordAppender(sessionProvider))
        }

        loggerProviderBuilder.addLogRecordProcessor(
            GlobalAttributesLogRecordAppender(
                config.getGlobalAttributesSupplier(),
            ),
        )
        for (processors in instrumentationProcessors) {
            if (!config.isSuppressed(processors.instrumentation.name)) {
                processors.logRecordProcessor?.let(loggerProviderBuilder::addLogRecordProcessor)
            }
        }
        val batchLogsProcessor: LogRecordProcessor =
            BatchLogRecordProcessor.builder(logsExporter).build()
        loggerProviderBuilder.addLogRecordProcessor(
            logRecordFilter?.let { FilteringLogRecordProcessor(batchLogsProcessor, it) } ?: batchLogsProcessor,
        )
        for (customizer in loggerProviderCustomizers) {
            loggerProviderBuilder = customizer(loggerProviderBuilder, context)
        }
        return loggerProviderBuilder.build()
    }

    private fun buildSpanExporter(): SpanExporter {
        val defaultExporter: SpanExporter = LoggingSpanExporter.create()
        return spanExporterCustomizer(defaultExporter)
    }

    private fun buildMetricExporter(): MetricExporter {
        val defaultExporter: MetricExporter = LoggingMetricExporter.create()
        return metricExporterCustomizer(defaultExporter)
    }

    private fun buildLogsExporter(): LogRecordExporter {
        val defaultExporter: LogRecordExporter = SystemOutLogRecordExporter.create()
        return logRecordExporterCustomizer(defaultExporter)
    }

    private fun buildMeterProvider(
        context: Context,
        metricExporter: MetricExporter,
        clock: Clock,
    ): SdkMeterProvider {
        val reader: MetricReader = PeriodicMetricReader.create(metricExporter)
        var meterProviderBuilder =
            SdkMeterProvider
                .builder()
                .registerMetricReader(reader)
                .setResource(resource)
                .setClock(clock)
        for (customizer in meterProviderCustomizers) {
            meterProviderBuilder = customizer(meterProviderBuilder, context)
        }
        return meterProviderBuilder.build()
    }

    private fun buildFinalPropagators(): ContextPropagators {
        val defaultPropagator: TextMapPropagator =
            composite(
                W3CTraceContextPropagator.getInstance(),
                W3CBaggagePropagator.getInstance(),
            )
        return ContextPropagators.create(propagatorCustomizer(defaultPropagator))
    }
}
