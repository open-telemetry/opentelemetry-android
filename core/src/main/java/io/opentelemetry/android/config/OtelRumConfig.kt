/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.config

import android.util.Log
import io.opentelemetry.android.common.RumConstants.OTEL_RUM_LOG_TAG
import io.opentelemetry.android.features.diskbuffering.DiskBufferingConfig
import io.opentelemetry.android.features.diskbuffering.DiskBufferingConfig.Companion.create
import io.opentelemetry.api.common.Attributes
import java.util.function.Supplier

/**
 * Configuration object for OpenTelemetry Android. The configuration items in this class will be
 * used in the OpenTelemetryRumBuilder to wire up and enable/disable various mobile instrumentation
 * components. Property reads are not threadsafe.
 */
class OtelRumConfig {
    private var globalAttributesSupplierImpl: Supplier<Attributes>? = null
    private var includeNetworkAttributes = true
    private var generateSdkInitializationEvents = false
    private var includeScreenAttributes = true
    private var includeSessionId = true
    private var discoverInstrumentations = true
    private val suppressedInstrumentations: MutableSet<String> = mutableSetOf()
    private var diskBufferingConfigImpl: DiskBufferingConfig = create()

    /**
     * Whether the tracing API is enabled. Toggle with using [setTracingDisabled]
     */
    var tracingEnabled = true
        private set

    /**
     * Whether the logging API is enabled. Toggle with using [setLoggingDisabled]
     */
    var loggingEnabled = true
        private set

    /**
     * Whether the metrics API is enabled. Toggle with using [setMetricsDisabled]
     */
    var metricsEnabled = true
        private set

    /**
     * Configures the set of global attributes to emit with every span and event. Any existing
     * configured attributes will be dropped. Default = none.
     */
    fun setGlobalAttributes(attributes: Attributes): OtelRumConfig {
        if (attributes.isEmpty) {
            return this
        }
        return setGlobalAttributes { attributes }
    }

    fun setGlobalAttributes(globalAttributesSupplier: Supplier<Attributes>?): OtelRumConfig {
        this.globalAttributesSupplierImpl = globalAttributesSupplier
        return this
    }

    fun hasGlobalAttributes(): Boolean = globalAttributesSupplierImpl != null

    fun getGlobalAttributesSupplier(): Supplier<Attributes> = globalAttributesSupplierImpl ?: Supplier { Attributes.empty() }

    /**
     * Disables the collection of runtime network attributes. See [CurrentNetworkProvider] for
     * more information. Default = true.
     *
     * @return this
     */
    fun disableNetworkAttributes(): OtelRumConfig {
        includeNetworkAttributes = false
        return this
    }

    /** Returns true if runtime network attributes are enabled, false otherwise.  */
    fun shouldIncludeNetworkAttributes(): Boolean = includeNetworkAttributes

    /**
     * Enables the collection of events related to the initialization of the OTel Android SDK
     * itself. Default = false.
     *
     * @return this
     */
    fun enableSdkInitializationEvents(): OtelRumConfig {
        generateSdkInitializationEvents = true
        return this
    }

    /**
     * Disables the collection of events related to the initialization of the OTel Android SDK
     * itself. Default = false.
     *
     * @return this
     */
    fun disableSdkInitializationEvents(): OtelRumConfig {
        generateSdkInitializationEvents = false
        return this
    }

    /** Returns true if the SDK is configured to generate initialization events, false otherwise.  */
    fun shouldGenerateSdkInitializationEvents(): Boolean = generateSdkInitializationEvents

    /**
     * Call this to disable the collection of screen attributes. See [ ] for more information. Default = true.
     *
     * @return this
     */
    fun disableScreenAttributes(): OtelRumConfig {
        includeScreenAttributes = false
        return this
    }

    /** Return true if the SDK should be configured to report screen attributes.  */
    fun shouldIncludeScreenAttributes(): Boolean = includeScreenAttributes

    /**
     * Call this to disable the automatic addition of the `session.id` attribute to spans and logs. Default = true.
     *
     * @return this
     */
    fun disableSessionId(): OtelRumConfig {
        includeSessionId = false
        return this
    }

    /**
     * Call this to enable the automatic addition of the `session.id` attribute to spans and logs.
     *
     * @return this
     */
    fun enableSessionId(): OtelRumConfig {
        includeSessionId = true
        return this
    }

    /** Return true if the SDK should be configured to add the `session.id` attribute to spans and logs. */
    fun shouldIncludeSessionId(): Boolean = includeSessionId

    /**
     * Return true if the RUM initialization should look for instrumentations in the
     * classpath and apply them automatically.
     */
    fun shouldDiscoverInstrumentations(): Boolean = discoverInstrumentations

    /**
     * Call this to disable the automatic search for instrumentations in the classpath.
     *
     * @return this
     */
    fun disableInstrumentationDiscovery(): OtelRumConfig {
        discoverInstrumentations = false
        return this
    }

    /**
     * Adds an instrumentation name to the list of suppressed instrumentations. Instrumentations
     * that have been suppressed will not be installed at startup.
     */
    fun suppressInstrumentation(instrumentationName: String): OtelRumConfig {
        suppressedInstrumentations.add(instrumentationName)
        return this
    }

    /**
     * Removes an instrumentation name from the list of suppressed instrumentations.
     * Instrumentations that have been suppressed will not be installed at startup.
     */
    fun allowInstrumentation(instrumentationName: String): OtelRumConfig {
        suppressedInstrumentations.remove(instrumentationName)
        return this
    }

    /** Returns false when the given instrumentation has been suppressed. True otherwise.  */
    fun isSuppressed(instrumentationName: String): Boolean = suppressedInstrumentations.contains(instrumentationName)

    /**
     * Enables or disables the tracing API for the SDK. When disabled, the SDK will provide no-op implementations to instrumentation
     * that use this API.
     */
    fun setTracingDisabled(): OtelRumConfig {
        tracingEnabled = false
        return this
    }

    /**
     * Enables or disables the logging API for the SDK. When disabled, the SDK will provide no-op implementations to instrumentation
     * that use this API.
     */
    fun setLoggingDisabled(): OtelRumConfig {
        loggingEnabled = false
        return this
    }

    /**
     * Enables or disables the metrics API for the SDK. When disabled, the SDK will provide no-op implementations to instrumentation
     * that use this API.
     */
    fun setMetricsDisabled(): OtelRumConfig {
        metricsEnabled = false
        return this
    }

    /**
     * Maximum batches per signal type in each periodic disk export. A null or non-positive
     * value leaves exports unlimited. Manual exports are unaffected.
     */
    var maxDiskExportBatchesPerSignal: Int? = null
        set(value) {
            if (value != null && value <= 0) {
                Log.w(OTEL_RUM_LOG_TAG, "Ignoring non-positive disk export batch limit")
                field = null
            } else {
                field = value
            }
        }

    fun getDiskBufferingConfig(): DiskBufferingConfig = diskBufferingConfigImpl

    /**
     * Sets the parameters for caching signals in disk in order to export them later.
     *
     * @return this
     */
    fun setDiskBufferingConfig(diskBufferingConfig: DiskBufferingConfig): OtelRumConfig {
        this.diskBufferingConfigImpl = diskBufferingConfig
        return this
    }
}
