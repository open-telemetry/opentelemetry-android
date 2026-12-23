/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity

import android.app.Activity
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.instrumentation.activity.startup.AppStartupTimer
import io.opentelemetry.android.instrumentation.activity.startup.TestAndroidClock
import io.opentelemetry.android.instrumentation.common.ScreenNameExtractor
import io.opentelemetry.android.internal.services.visiblescreen.VisibleScreenTracker
import io.opentelemetry.android.semconv.StartAttributes.START_TYPE_KEY
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_NAME
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(IncubatingApi::class)
internal class ActivityInstanceTelemetryTest {
    private companion object {
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    @Test
    fun distinctActivityInstancesExportDistinctScreenNames() {
        verifyScreenNames { cache, first, second ->
            val harness = ActivityCallbackTestHarness(ActivityCallbacks(cache))
            harness.runActivityCreationLifecycle(first)
            harness.runActivityPausedLifecycle(first)
            harness.runActivityCreationLifecycle(second)
            harness.runActivityStoppedFromPausedLifecycle(first)
        }
    }

    @Test
    fun distinctActivityInstancesExportDistinctScreenNamesPre29() {
        verifyScreenNames { cache, first, second ->
            val harness = Pre29ActivityCallbackTestHarness(Pre29ActivityCallbacks(cache))
            harness.runActivityCreationLifecycle(first)
            harness.runActivityPausedLifecycle(first)
            harness.runActivityCreationLifecycle(second)
            harness.runActivityStoppedFromPausedLifecycle(first)
        }
    }

    @Test
    fun startupClassificationSurvivesActivityRecreation() {
        verifyStartupClassification { cache, first, second ->
            val harness = ActivityCallbackTestHarness(ActivityCallbacks(cache))
            harness.runActivityCreationLifecycle(first)
            harness.runActivityDestroyedFromRunningLifecycle(first)
            harness.runActivityCreationLifecycle(second)
            harness.runActivityStoppedFromRunningLifecycle(second)
            harness.runActivityRestartedLifecycle(second)
        }
    }

    @Test
    fun startupClassificationSurvivesActivityRecreationPre29() {
        verifyStartupClassification { cache, first, second ->
            val harness = Pre29ActivityCallbackTestHarness(Pre29ActivityCallbacks(cache))
            harness.runActivityCreationLifecycle(first)
            harness.runActivityDestroyedFromRunningLifecycle(first)
            harness.runActivityCreationLifecycle(second)
            harness.runActivityStoppedFromRunningLifecycle(second)
            harness.runActivityRestartedLifecycle(second)
        }
    }

    private fun verifyStartupClassification(runLifecycle: (ActivityTracerCache, Activity, Activity) -> Unit) {
        val tracer = otelTesting.openTelemetry.getTracer("testTracer")
        val startupTimer = AppStartupTimer()
        startupTimer.start(tracer, TestAndroidClock)
        val visibleScreenTracker = mockk<VisibleScreenTracker>()
        every { visibleScreenTracker.previouslyVisibleScreen } returns null
        val cache = ActivityTracerCache(tracer, visibleScreenTracker, startupTimer, ScreenNameExtractor { "Activity" })

        runLifecycle(cache, mockk<Activity>(), mockk<Activity>())

        val startupSpans = otelTesting.spans.filter { it.name == "AppStart" }
        assertThat(startupSpans.map { it.attributes.get(START_TYPE_KEY) }).containsExactly("cold", "warm", "hot")
        val creationSpan = otelTesting.spans.single { it.name == "Created" }
        assertThat(creationSpan.parentSpanId).isEqualTo(startupSpans.first().spanId)
    }

    private fun verifyScreenNames(runLifecycle: (ActivityTracerCache, Activity, Activity) -> Unit) {
        val first = mockk<Activity>()
        val second = mockk<Activity>()
        assertThat(first).isNotSameAs(second)
        assertThat(first.javaClass).isEqualTo(second.javaClass)

        val extractor = mockk<ScreenNameExtractor>()
        every { extractor.extract(first) } returns "Product A"
        every { extractor.extract(second) } returns "Product B"
        val visibleScreenTracker = mockk<VisibleScreenTracker>()
        every { visibleScreenTracker.previouslyVisibleScreen } returns null
        val cache =
            ActivityTracerCache(
                otelTesting.openTelemetry.getTracer("testTracer"),
                visibleScreenTracker,
                AppStartupTimer(),
                extractor,
            )
        runLifecycle(cache, first, second)

        val spans = otelTesting.spans
        assertThat(spans).hasSize(4)
        assertThat(spans.map { it.attributes.get(stringKey(APP_SCREEN_NAME)) })
            .containsExactly("Product A", "Product A", "Product B", "Product A")
    }
}
