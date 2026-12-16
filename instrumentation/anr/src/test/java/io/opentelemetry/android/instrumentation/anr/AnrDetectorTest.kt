/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package io.opentelemetry.android.instrumentation.anr

import android.os.Looper
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.internal.services.applifecycle.AppLifecycle
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@ExtendWith(MockKExtension::class)
internal class AnrDetectorTest {
    @MockK
    private lateinit var mainLooper: Looper

    @RelaxedMockK
    private lateinit var scheduler: ScheduledExecutorService

    @RelaxedMockK
    private lateinit var appLifecycle: AppLifecycle

    @Test
    fun shouldInstallInstrumentation() {
        every { mainLooper.thread } returns Thread()
        val openTelemetry = mockk<OpenTelemetry>(relaxed = true)

        val extractor =
            EventAttributesExtractor { _, _: Array<StackTraceElement> ->
                Attributes.of(AttributeKey.stringKey("test.key"), "abc")
            }
        val anrDetector =
            AnrDetector(
                mutableListOf(extractor),
                mainLooper,
                scheduler,
                appLifecycle,
                openTelemetry,
            )
        anrDetector.start()

        // verify that the ANR scheduler was started
        verify(exactly = 1) {
            scheduler.scheduleWithFixedDelay(
                any<AnrWatcher>(),
                1L,
                1L,
                TimeUnit.SECONDS,
            )
        }

        // verify that an application listener was installed
        verify(exactly = 1) {
            appLifecycle.registerListener(any())
        }
    }

    @Test
    fun shouldStopInstrumentation() {
        every { mainLooper.thread } returns Thread()
        val openTelemetry = mockk<OpenTelemetry>(relaxed = true)

        val anrDetector =
            AnrDetector(
                emptyList(),
                mainLooper,
                scheduler,
                appLifecycle,
                openTelemetry,
            )
        anrDetector.start()
        anrDetector.stop()

        verify(exactly = 1) {
            appLifecycle.unregisterListener(any())
        }
    }

    @Test
    fun shouldHandleStopBeforeStart() {
        val openTelemetry = mockk<OpenTelemetry>(relaxed = true)

        val anrDetector =
            AnrDetector(
                emptyList(),
                mainLooper,
                scheduler,
                appLifecycle,
                openTelemetry,
            )
        anrDetector.stop()

        verify(exactly = 0) {
            appLifecycle.unregisterListener(any())
        }
    }
}
