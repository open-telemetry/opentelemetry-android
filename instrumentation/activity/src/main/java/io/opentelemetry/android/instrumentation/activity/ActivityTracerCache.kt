/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity

import android.app.Activity
import androidx.annotation.VisibleForTesting
import io.opentelemetry.android.instrumentation.activity.startup.AppStartupTimer
import io.opentelemetry.android.instrumentation.common.ActiveSpan
import io.opentelemetry.android.instrumentation.common.ScreenNameExtractor
import io.opentelemetry.android.internal.services.visiblescreen.VisibleScreenTracker
import io.opentelemetry.api.trace.Tracer
import java.util.IdentityHashMap

/**
 * Encapsulates the fact that we have an ActivityTracer instance per Activity, and provides
 * convenience methods for adding events and starting spans.
 */
internal class ActivityTracerCache
    @VisibleForTesting
    internal constructor(
        private val tracerFactory: (Activity, ActivityTracer.StartupState) -> ActivityTracer,
    ) {
        private val tracersByActivity: MutableMap<Activity, ActivityTracer> = IdentityHashMap()
        private val startupStatesByActivityClassName: MutableMap<String, ActivityTracer.StartupState> = mutableMapOf()

        constructor(
            tracer: Tracer,
            visibleScreenTracker: VisibleScreenTracker,
            startupTimer: AppStartupTimer,
            screenNameExtractor: ScreenNameExtractor,
        ) : this({ activity: Activity, startupState: ActivityTracer.StartupState ->
            ActivityTracer(
                activity = activity,
                activeSpan = ActiveSpan(visibleScreenTracker::previouslyVisibleScreen),
                tracer = tracer,
                appStartupTimer = startupTimer,
                screenName = screenNameExtractor.extract(activity),
                startupState = startupState,
            )
        })

        fun addEvent(
            activity: Activity,
            eventName: String,
        ): ActivityTracer = getTracer(activity).addEvent(eventName)

        fun startSpanIfNoneInProgress(
            activity: Activity,
            spanName: String,
        ): ActivityTracer = getTracer(activity).startSpanIfNoneInProgress(spanName)

        fun initiateRestartSpanIfNecessary(activity: Activity): ActivityTracer {
            val isMultiActivityApp = startupStatesByActivityClassName.size > 1
            return getTracer(activity).initiateRestartSpanIfNecessary(isMultiActivityApp)
        }

        fun startActivityCreation(activity: Activity): ActivityTracer = getTracer(activity).startActivityCreation()

        fun endActivityTracing(activity: Activity) {
            tracersByActivity.remove(activity)?.endActiveSpan()
        }

        private fun getTracer(activity: Activity): ActivityTracer =
            tracersByActivity.getOrPut(activity) {
                val className = activity.javaClass.name
                val startupState = startupStatesByActivityClassName[className] ?: ActivityTracer.StartupState()
                tracerFactory(activity, startupState).also {
                    startupStatesByActivityClassName[className] = startupState
                }
            }
    }
