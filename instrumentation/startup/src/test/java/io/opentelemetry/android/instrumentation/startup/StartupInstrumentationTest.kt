/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package io.opentelemetry.android.instrumentation.startup

import android.app.Application
import io.mockk.Called
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.internal.initialization.InitializationEvents
import io.opentelemetry.android.openTelemetryKotlin
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class StartupInstrumentationTest {
    companion object {
        @JvmField
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    private lateinit var instrumentation: StartupInstrumentation

    @BeforeEach
    fun setUp() {
        instrumentation = StartupInstrumentation()
    }

    @AfterEach
    fun tearDown() {
        InitializationEvents.resetForTest()
    }

    @Test
    fun `Call finish on SdkInitializationEvents`() {
        val sdkInitializationEvents = mockk<SdkInitializationEvents>()
        every { sdkInitializationEvents.finish(any()) } just Runs
        InitializationEvents.set(sdkInitializationEvents)

        val openTelemetryRum = makeOpenTelemetryRum()
        instrumentation.install(makeContext(), openTelemetryRum)

        val openTelemetryKotlin = openTelemetryRum.openTelemetryKotlin
        verify {
            sdkInitializationEvents.finish(openTelemetryKotlin)
        }
    }

    @Test
    fun `No action when the InitializationEvents instance is not SdkInitializationEvents`() {
        val initializationEvents = mockk<InitializationEvents>()
        InitializationEvents.set(initializationEvents)

        instrumentation.install(makeContext(), makeOpenTelemetryRum())

        verify { initializationEvents wasNot Called }
    }

    private fun makeContext(): Application = mockk<Application>()

    private fun makeOpenTelemetryRum(): OpenTelemetryRum =
        mockk<OpenTelemetryRum> {
            every { openTelemetry } returns otelTesting.openTelemetry
            every { sessionProvider } returns mockk()
            every { clock } returns Clock.getDefault()
        }
}
