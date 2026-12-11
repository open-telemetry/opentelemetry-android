/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.anr

import android.content.Context
import android.os.Looper
import androidx.annotation.VisibleForTesting
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.internal.services.Services.Companion.get
import io.opentelemetry.android.openTelemetryKotlin
import io.opentelemetry.kotlin.ExperimentalApi
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/** Entry point for [AnrDetector].  */
@OptIn(ExperimentalApi::class)
@AutoService(AndroidInstrumentation::class)
class AnrInstrumentation : AndroidInstrumentation {
    private val additionalExtractors: MutableList<EventAttributesExtractor<Array<StackTraceElement>>> =
        mutableListOf()
    private var mainLooper: Looper? = null
    private var scheduler: ScheduledExecutorService? = null
    private var schedulerFactory: () -> ScheduledExecutorService = { Executors.newScheduledThreadPool(1) }

    private var anrDetector: AnrDetector? = null

    /** Adds an [EventAttributesExtractor] that will extract additional attributes.  */
    fun addAttributesExtractor(extractor: EventAttributesExtractor<Array<StackTraceElement>>): AnrInstrumentation {
        additionalExtractors.add(extractor)
        return this
    }

    /** Sets a custom [Looper] to run on. Useful for testing.  */
    @VisibleForTesting
    fun setMainLooper(looper: Looper): AnrInstrumentation {
        mainLooper = looper
        return this
    }

    @VisibleForTesting
    internal fun setSchedulerFactory(factory: () -> ScheduledExecutorService): AnrInstrumentation {
        schedulerFactory = factory
        return this
    }

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        if (anrDetector != null) {
            return
        }
        val activeScheduler = schedulerFactory()
        scheduler = activeScheduler
        val looper = mainLooper ?: Looper.getMainLooper()
        val detector =
            AnrDetector(
                additionalExtractors,
                looper,
                activeScheduler,
                get(context).appLifecycle,
                openTelemetryRum.openTelemetryKotlin,
            )
        detector.start()
        anrDetector = detector
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        anrDetector?.stop()
        anrDetector = null
        scheduler?.shutdownNow()
        scheduler = null
    }

    override val name: String = "anr"
}
