/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl.instrumentation

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.dsl.OpenTelemetryDslMarker
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader

/**
 * Type-safe config DSL that controls how instrumentation should behave.
 */
@OpenTelemetryDslMarker
class InstrumentationConfiguration internal constructor(
    private val config: OtelRumConfig,
    private val instrumentationLoader: AndroidInstrumentationLoader,
) {
    private val activity: ActivityLifecycleConfiguration by lazy {
        ActivityLifecycleConfiguration(config, instrumentationLoader)
    }
    private val fragment: FragmentLifecycleConfiguration by lazy {
        FragmentLifecycleConfiguration(config, instrumentationLoader)
    }
    private val anr: AnrReporterConfiguration by lazy { AnrReporterConfiguration(config, instrumentationLoader) }
    private val crash: CrashReporterConfiguration by lazy { CrashReporterConfiguration(config, instrumentationLoader) }
    private val networkMonitoring: NetworkMonitoringConfiguration by lazy {
        NetworkMonitoringConfiguration(config, instrumentationLoader)
    }
    private val slowRendering: SlowRenderingReporterConfiguration by lazy {
        SlowRenderingReporterConfiguration(config, instrumentationLoader)
    }

    private val screenOrientation: ScreenOrientationConfiguration by lazy {
        ScreenOrientationConfiguration(config, instrumentationLoader)
    }

    internal val httpTelemetry = HttpTelemetryConfiguration()

    @Incubating
    internal val vitals = VitalsConfiguration(config)

    /**
     * Configures activity lifecycle instrumentation.
     */
    fun activity(configure: ActivityLifecycleConfiguration.() -> Unit) {
        activity.configure()
    }

    /**
     * Configures fragment lifecycle instrumentation.
     */
    fun fragment(configure: FragmentLifecycleConfiguration.() -> Unit) {
        fragment.configure()
    }

    /**
     * Configures ANR detection instrumentation.
     */
    fun anrReporter(configure: AnrReporterConfiguration.() -> Unit) {
        anr.configure()
    }

    /**
     * Configures crash reporting instrumentation.
     */
    fun crashReporter(configure: CrashReporterConfiguration.() -> Unit) {
        crash.configure()
    }

    /**
     * Configures network change instrumentation.
     */
    fun networkMonitoring(configure: NetworkMonitoringConfiguration.() -> Unit) {
        networkMonitoring.configure()
    }

    /**
     * Configures slow render event instrumentation.
     */
    fun slowRenderingReporter(configure: SlowRenderingReporterConfiguration.() -> Unit) {
        slowRendering.configure()
    }

    /**
     * Configures screen orientation event instrumentation
     */
    fun screenOrientation(configure: ScreenOrientationConfiguration.() -> Unit) {
        screenOrientation.configure()
    }

    /**
     * Configures HTTP telemetry.
     */
    @Incubating
    fun httpTelemetry(configure: HttpTelemetryConfiguration.() -> Unit) {
        httpTelemetry.configure()
    }

    /**
     * Configures app CPU and memory readings.
     */
    @Incubating
    fun vitals(configure: VitalsConfiguration.() -> Unit) {
        vitals.configure()
    }

    /**
     * Suppresses the named instrumentations so they will not be installed at startup.
     *
     * The values passed here must match the instrumentation names as exposed by
     * AndroidInstrumentation.
     */
    fun suppressing(vararg instrumentationsToExclude: String) {
        instrumentationsToExclude.forEach {
            config.suppressInstrumentation(it)
        }
    }

    /**
     * Disables automatic discovery of instrumentations on the classpath.
     *
     * When disabled, classpath instrumentations will not be installed unless they are added
     * programmatically (e.g., via the underlying RumBuilder/OpenTelemetryRumBuilder APIs).
     */
    fun disableInstrumentationAutoDiscovery() {
        config.disableInstrumentationDiscovery()
    }
}
