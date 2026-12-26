/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.slowrendering

import android.app.Activity
import android.content.ComponentName
import android.os.Build
import android.os.Handler
import android.view.FrameMetrics
import android.view.Window
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.CapturingSlot
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit4.MockKRule
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.semconv.AppAttributes.APP_JANK_FRAME_COUNT_KEY
import io.opentelemetry.android.semconv.AppAttributes.APP_JANK_PERIOD_KEY
import io.opentelemetry.android.semconv.AppAttributes.APP_JANK_THRESHOLD_KEY
import io.opentelemetry.android.semconv.events.AppJankEvent.Companion.APP_JANK_EVENT_NAME
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.toOtelKotlinApi
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import kotlinx.coroutines.Runnable
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.ref.WeakReference
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.N])
class SlowRenderListenerTest {
    @get:Rule
    var otelTesting: OpenTelemetryRule = OpenTelemetryRule.create()

    @get:Rule
    var mocks = MockKRule(this)

    @MockK
    lateinit var frameMetricsHandler: Handler

    @RelaxedMockK
    lateinit var activity: Activity

    @RelaxedMockK
    lateinit var frameMetrics: FrameMetrics

    @RelaxedMockK
    internal lateinit var jankReporter: JankReporter
    private lateinit var executorService: ScheduledExecutorService

    internal lateinit var activityListenerCaptor: CapturingSlot<PerActivityListener>

    @Before
    fun setup() {
        activityListenerCaptor = slot()
        executorService = Executors.newSingleThreadScheduledExecutor()
        val componentName = ComponentName("io.otel", "Komponent")
        every { activity.componentName } returns componentName
    }

    @Test
    fun add() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )

        testInstance.onActivityResumed(activity)

        verify {
            activity.window.addOnFrameMetricsAvailableListener(
                capture(activityListenerCaptor),
                eq(frameMetricsHandler),
            )
        }

        assertThat(activityListenerCaptor.captured.getActivityName())
            .isEqualTo("io.otel/Komponent")
    }

    @Test
    fun resumeAndPauseDoNotPropagateExceptions() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )
        every {
            activity.window.addOnFrameMetricsAvailableListener(any(), any())
        } throws IllegalStateException("boom")
        every {
            activity.window.removeOnFrameMetricsAvailableListener(any())
        } throws IllegalStateException("boom")

        testInstance.onActivityResumed(activity)
        testInstance.onActivityPaused(activity)
    }

    @Test
    fun removeBeforeAddOk() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )

        testInstance.onActivityPaused(activity)

        confirmVerified(activity)
        assertThat(otelTesting.spans).hasSize(0)
    }

    @Test
    fun addAndRemove() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )

        testInstance.onActivityResumed(activity)
        testInstance.onActivityPaused(activity)

        verify {
            activity.window.addOnFrameMetricsAvailableListener(
                capture(activityListenerCaptor),
                eq(frameMetricsHandler),
            )
        }
        verify { activity.window.removeOnFrameMetricsAvailableListener(eq(activityListenerCaptor.captured)) }

        assertThat(otelTesting.spans).hasSize(0)
    }

    @Test
    fun removeWithMetrics() {
        jankReporter = createEventReporter()
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ofMillis(1500),
            )

        testInstance.onActivityResumed(activity)

        verify {
            activity.window.addOnFrameMetricsAvailableListener(
                capture(activityListenerCaptor),
                any(),
            )
        }
        val listener = activityListenerCaptor.captured
        for (duration in makeSomeDurations()) {
            every { frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns duration
            listener.onFrameMetricsAvailable(null, frameMetrics, 0)
        }

        testInstance.onActivityPaused(activity)

        assertLogContent(periodSeconds = 1.5)
    }

    @Test
    fun start() {
        val exec = mockk<ScheduledExecutorService>(relaxed = true)
        every {
            exec.scheduleWithFixedDelay(
                any(),
                eq(1001L),
                eq(1001L),
                eq(TimeUnit.MILLISECONDS),
            )
        } answers {
            val runnable = invocation.args[0] as Runnable
            runnable.run() // just call it immediately
            null
        }

        jankReporter = createEventReporter()
        val testInstance =
            SlowRenderListener(
                jankReporter,
                exec,
                frameMetricsHandler,
                Duration.ofMillis(1001),
            )

        testInstance.onActivityResumed(activity)

        verify {
            activity.window.addOnFrameMetricsAvailableListener(
                capture(activityListenerCaptor),
                any(),
            )
        }
        val listener = activityListenerCaptor.captured
        for (duration in makeSomeDurations()) {
            every { frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns duration
            listener.onFrameMetricsAvailable(null, frameMetrics, 0)
        }

        testInstance.start()

        assertLogContent(periodSeconds = 1.001)
    }

    @Test
    fun slowLayoutExportsOnlySlowFrameEvent() {
        reportFrameWithFastDraw(98L)

        val event = otelTesting.logRecords.single()
        assertThat(event.eventName).isEqualTo(APP_JANK_EVENT_NAME)
        assertThat(event.attributes.get(APP_JANK_THRESHOLD_KEY)).isEqualTo(0.016)
        assertThat(event.attributes.get(APP_JANK_FRAME_COUNT_KEY)).isEqualTo(1L)
    }

    @Test
    fun frozenLayoutExportsBothSlowAndFrozenFrameEvents() {
        reportFrameWithFastDraw(831L)

        val events = otelTesting.logRecords
        assertThat(events.map { it.eventName }).containsExactly(APP_JANK_EVENT_NAME, APP_JANK_EVENT_NAME)
        assertThat(events.map { it.attributes.get(APP_JANK_THRESHOLD_KEY) }).containsExactly(0.016, 0.7)
        assertThat(events.map { it.attributes.get(APP_JANK_FRAME_COUNT_KEY) }).containsExactly(1L, 1L)
    }

    private fun reportFrameWithFastDraw(totalMs: Long) {
        val listener = PerActivityListener(activity)
        every { frameMetrics.getMetric(FrameMetrics.DRAW_DURATION) } returns TimeUnit.MILLISECONDS.toNanos(2)
        every { frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns TimeUnit.MILLISECONDS.toNanos(totalMs)
        listener.onFrameMetricsAvailable(null, frameMetrics, 0)
        createEventReporter().reportSlow(listener.resetMetrics(), 1.0, listener.getActivityName())
    }

    @Test
    fun activityListenerIgnoresUnavailableTotalDuration() {
        val listener = PerActivityListener(activity)
        every { frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns -1L

        listener.onFrameMetricsAvailable(null, frameMetrics, 0)

        assertThat(listener.resetMetrics()).isEmpty()
    }

    @Test
    fun activityListenerSkipsFirstFrame() {
        val listener = PerActivityListener(activity)
        every { frameMetrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) } returns 1L
        listener.onFrameMetricsAvailable(null, frameMetrics, 99)
        verify(exactly = 0) { frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION) }
    }

    @Test
    fun perActivityListenerDoesNotRetainActivity() {
        val activityFields =
            PerActivityListener::class.java.declaredFields.filter {
                Activity::class.java.isAssignableFrom(it.type)
            }
        assertThat(activityFields).isEmpty()
    }

    @Test
    fun perActivityListenerAllowsActivityToBeGarbageCollected() {
        var localActivity: Activity? = TestActivity()
        val weakRef = WeakReference(localActivity)
        val listener = PerActivityListener(localActivity!!)
        localActivity = null

        forceGarbageCollection()

        assertThat(weakRef.get()).isNull()
        assertThat(listener.getActivityName()).isEqualTo("io.otel/TestComponent")
    }

    @Test
    fun slowRenderListenerDoesNotPreventActivityGarbageCollection() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )

        var localActivity: Activity? = TestActivity()
        val weakRef = WeakReference(localActivity)

        testInstance.onActivityResumed(localActivity!!)
        localActivity = null

        forceGarbageCollection()

        assertThat(weakRef.get()).isNull()
    }

    @Test
    fun shutdownHandlesGarbageCollectedActivityWithoutCrashing() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ZERO,
            )

        var localActivity: Activity? = TestActivity()

        testInstance.onActivityResumed(localActivity!!)
        localActivity = null

        forceGarbageCollection()

        // Calling shutdown when the weak key has been collected must not throw NPE
        testInstance.shutdown()
    }

    @Test
    fun reportSlowRendersExpungesGarbageCollectedEntries() {
        val testInstance =
            SlowRenderListener(
                jankReporter,
                executorService,
                frameMetricsHandler,
                Duration.ofSeconds(1),
            )

        var localActivity: Activity? = TestActivity()

        testInstance.onActivityResumed(localActivity!!)
        localActivity = null

        forceGarbageCollection()

        val reportSlowRendersMethod =
            SlowRenderListener::class.java.getDeclaredMethod("reportSlowRenders").apply {
                isAccessible = true
            }
        reportSlowRendersMethod.invoke(testInstance)

        val activitiesField =
            SlowRenderListener::class.java.getDeclaredField("activities").apply {
                isAccessible = true
            }
        val activities = activitiesField.get(testInstance) as Map<*, *>
        assertThat(activities).isEmpty()
    }

    @Suppress("ExplicitGarbageCollectionCall")
    private fun forceGarbageCollection() {
        repeat(5) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            try {
                Thread.sleep(20)
            } catch (ignored: InterruptedException) {
                // Expected during test GC wait loop
            }
        }
    }

    private class TestActivity : Activity() {
        override fun getComponentName(): ComponentName = ComponentName("io.otel", "TestComponent")

        override fun getWindow(): Window = mockk(relaxed = true)
    }

    private fun makeSomeDurations(): List<Long> =
        listOf(
            5L,
            11L,
            101L, // slow
            701L, // frozen
            17L, // slow
            17L, // slow
            16L,
            11L,
        ).map { duration ->
            TimeUnit.MILLISECONDS.toNanos(
                duration,
            )
        }

    private fun createEventReporter(): JankReporter {
        val eventLogger: Logger =
            otelTesting.openTelemetry
                .toOtelKotlinApi()
                .loggerProvider
                .getLogger("JANK!")
        return EventJankReporter(eventLogger, SLOW_THRESHOLD_MS / 1000.0)
            .combine(EventJankReporter(eventLogger, FROZEN_THRESHOLD_MS / 1000.0))
    }

    private fun assertLogContent(periodSeconds: Double) {
        assertThat(otelTesting.logRecords).hasSize(2)

        val slowLog = otelTesting.logRecords[0]
        assertThat(slowLog.eventName).isEqualTo(APP_JANK_EVENT_NAME)
        assertThat(slowLog.attributes.get(APP_JANK_FRAME_COUNT_KEY)).isEqualTo(4)
        assertThat(slowLog.attributes.get(APP_JANK_PERIOD_KEY)).isEqualTo(periodSeconds)
        assertThat(slowLog.attributes.get(APP_JANK_THRESHOLD_KEY)).isEqualTo(0.016)

        val frozenLog = otelTesting.logRecords[1]
        assertThat(frozenLog.eventName).isEqualTo(APP_JANK_EVENT_NAME)
        assertThat(frozenLog.attributes.get(APP_JANK_FRAME_COUNT_KEY)).isEqualTo(1)
        assertThat(frozenLog.attributes.get(APP_JANK_PERIOD_KEY)).isEqualTo(periodSeconds)
        assertThat(frozenLog.attributes.get(APP_JANK_THRESHOLD_KEY)).isEqualTo(0.7)
    }
}
