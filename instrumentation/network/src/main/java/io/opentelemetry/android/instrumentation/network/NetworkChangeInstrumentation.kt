/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.network

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.internal.services.Services.Companion.get
import io.opentelemetry.android.internal.services.network.CurrentNetwork
import io.opentelemetry.android.internal.services.network.NetworkProviderHolder
import io.opentelemetry.api.common.AttributesBuilder

/**
 * A tag interface for an extractor that can add attributes from the [CurrentNetwork].
 */
fun interface NetworkAttributesExtractor : (AttributesBuilder, CurrentNetwork) -> Unit

/** Generates telemetry for when the network status changes.  */
@AutoService(AndroidInstrumentation::class)
class NetworkChangeInstrumentation : AndroidInstrumentation {
    @VisibleForTesting
    internal val additionalAttributeExtractors: MutableList<NetworkAttributesExtractor> = ArrayList()

    @VisibleForTesting
    internal var networkApplicationListener: NetworkApplicationListener? = null

    override val name = "network"

    /** Adds a [NetworkAttributesExtractor] that can add Attributes from the [CurrentNetwork].  */
    fun addAttributesExtractor(attributeExtractor: NetworkAttributesExtractor): NetworkChangeInstrumentation {
        additionalAttributeExtractors.add(attributeExtractor)
        return this
    }

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val extractors = listOf(NetworkChangeAttributesExtractor()) + additionalAttributeExtractors
        val networkProvider = NetworkProviderHolder.get(context)
        val logger = openTelemetryRum.openTelemetry.logsBridge["io.opentelemetry.network"]
        val appLifecycle = get(context).appLifecycle
        // AppLifecycle only reports transitions, so installation may have missed the first onStart.
        val processState = ProcessLifecycleOwner.get().lifecycle.currentState
        val listener =
            NetworkApplicationListener(
                networkProvider,
                initiallyForeground = processState.isAtLeast(Lifecycle.State.STARTED),
            )
        appLifecycle.registerListener(listener)
        listener.startMonitoring(logger, extractors)
        networkApplicationListener = listener
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        networkApplicationListener?.let { listener ->
            listener.stopMonitoring()
            get(context).appLifecycle.unregisterListener(listener)
        }
        networkApplicationListener = null
    }
}
