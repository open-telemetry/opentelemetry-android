/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.ProcessLifecycleOwner
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader
import io.opentelemetry.android.instrumentation.InstrumentationConfigurators
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateWatcher
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.common.Clock

class SdkPreconfiguredRumBuilder internal constructor(
    private val context: Context,
    private val sdk: OpenTelemetrySdk,
    private val sessionProvider: SessionProvider,
    private val config: OtelRumConfig,
    private val clock: Clock,
    private val instrumentationLoader: AndroidInstrumentationLoader,
    private val appLifecycleListeners: List<ApplicationStateListener> = emptyList(),
) {
    private var onShutdown: Runnable = Runnable {} // nop
    private val instrumentations = mutableListOf<AndroidInstrumentation>()

    /**
     * Adds an instrumentation to be applied as a part of the [build] method call.
     *
     * @return `this`
     */
    fun addInstrumentation(instrumentation: AndroidInstrumentation): SdkPreconfiguredRumBuilder {
        instrumentations.add(instrumentation)
        return this
    }

    /**
     * Call this to provide a shutdown hook that will be called when the OpenTelemetryRum
     * instance is shut down.
     */
    fun setShutdownHook(onShutdown: Runnable): SdkPreconfiguredRumBuilder {
        this.onShutdown = onShutdown
        return this
    }

    /**
     * Creates a new instance of [io.opentelemetry.android.OpenTelemetryRum] with the settings of this [ ].
     *
     * This method uses a preconfigured OpenTelemetry SDK and install built-in system
     * instrumentations in the passed-in Android [Context].
     *
     * @return A new [io.opentelemetry.android.OpenTelemetryRum] instance.
     */
    fun build(): OpenTelemetryRum {
        if ((context as? Application) == null) {
            Log.w(
                RumConstants.OTEL_RUM_LOG_TAG,
                "Cannot retrieve applicationContext. This indicates the OpenTelemetry SDK was " +
                    "initialized outside of the Application subclass too early using an " +
                    "inappropriate context. Functionality that relies on lifecycle callbacks will " +
                    "not work until you resolve this problem.",
            )
        }

        val enabledInstrumentations = getEnabledInstrumentations()
        val openTelemetryRum =
            OpenTelemetryRumImpl(
                openTelemetry =
                    DisableableOpenTelemetry(
                        delegate = sdk,
                        tracingEnabled = config.tracingEnabled,
                        loggingEnabled = config.loggingEnabled,
                        metricsEnabled = config.metricsEnabled,
                    ),
                sessionProvider = sessionProvider,
                clock = clock,
            )
        val appLifecycle = ApplicationStateWatcher()
        (appLifecycleListeners + enabledInstrumentations.map { it.asAppLifecycleListener() }).forEach(appLifecycle::registerListener)
        openTelemetryRum.onShutdown =
            Runnable {
                ProcessLifecycleOwner.get().lifecycle.removeObserver(appLifecycle)
                for (instrumentation in enabledInstrumentations) {
                    try {
                        instrumentation.uninstall(context, openTelemetryRum)
                    } catch (e: Exception) {
                        Log.w(
                            RumConstants.OTEL_RUM_LOG_TAG,
                            "Failed to uninstall instrumentation '${instrumentation.name}'",
                            e,
                        )
                    }
                }
                sdk.shutdown()
                onShutdown.run()
            }

        // Install the crash flush handler before instrumentations so that any
        // UncaughtExceptionHandler set by an instrumentation (e.g. the crash reporter)
        // wraps it. The instrumentation then records its crash telemetry, this handler
        // flushes it, and only afterwards is the platform handler - which terminates the
        // process - invoked.
        CrashFlushHandler(sdk).install()

        val configurator = InstrumentationConfigurators.create()
        // Install instrumentations
        for (instrumentation in enabledInstrumentations) {
            try {
                configurator.configure(instrumentation)
                instrumentation.install(context, openTelemetryRum)
            } catch (e: Exception) {
                Log.w(
                    RumConstants.OTEL_RUM_LOG_TAG,
                    "Failed to install instrumentation '${instrumentation.name}'",
                    e,
                )
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(appLifecycle)

        return openTelemetryRum
    }

    private fun AndroidInstrumentation.asAppLifecycleListener() =
        object : ApplicationStateListener {
            override fun onApplicationForegrounded() = this@asAppLifecycleListener.onForeground()

            override fun onApplicationBackgrounded() = this@asAppLifecycleListener.onBackground()
        }

    /**
     * Enabled means non-suppressed. This method returns all non-suppressed instrumentations, and may
     * reorder them so that session and native crash instrumentation (when enabled/available) are
     * at the front of the list.
     */
    internal fun getEnabledInstrumentations(): List<AndroidInstrumentation> {
        val instrumentations = getInstrumentations().filter { inst -> !config.isSuppressed(inst.name) }
        val result = instrumentations.toMutableList()
        val sessionInstrumentation = instrumentations.find { it.name == "session" }
        sessionInstrumentation?.let {
            // If session instrumentation is available, slam it to the front of the list.
            // This helps prevent a session id from being created before the observers can be added.
            result.remove(it)
            result.add(0, it)
        }
        val nativeCrashInstrumentation = instrumentations.find { it.name == "native-crash" }
        nativeCrashInstrumentation?.let {
            result.remove(it)
            result.add(if (sessionInstrumentation == null) 0 else 1, it)
        }
        return result.toList()
    }

    private fun getInstrumentations(): List<AndroidInstrumentation> {
        if (config.shouldDiscoverInstrumentations()) {
            instrumentations.addAll(instrumentationLoader.getAll())
        }

        return instrumentations
    }
}
