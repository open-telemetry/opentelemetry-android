/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import android.content.Context
import android.os.Process
import android.os.SystemClock
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.OpenTelemetryRumBuilder
import io.opentelemetry.android.agent.FakeClock
import io.opentelemetry.android.agent.FakeInstrumentationLoader
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer
import io.opentelemetry.sdk.logs.SdkLoggerProviderBuilder
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

@OptIn(Incubating::class)
class VitalsConfigurationTest {
    private val otelConfig =
        OpenTelemetryConfiguration(
            clock = FakeClock(),
            instrumentationLoader = FakeInstrumentationLoader(),
        )
    private val vitals get() = otelConfig.instrumentations.vitals

    private val tracerCustomizers = mutableListOf<(SdkTracerProviderBuilder, Context) -> SdkTracerProviderBuilder>()
    private val loggerCustomizers = mutableListOf<(SdkLoggerProviderBuilder, Context) -> SdkLoggerProviderBuilder>()
    private val builder =
        mockk<OpenTelemetryRumBuilder>(relaxed = true) {
            every { registerTracerProviderCustomizer(capture(tracerCustomizers)) } returns this
            every { registerLoggerProviderCustomizer(capture(loggerCustomizers)) } returns this
        }

    private fun configure() = OpenTelemetryRumInitializer.configureVitals(builder, otelConfig, otelConfig.rumConfig)

    @Test
    fun `is off by default`() {
        configure()

        verify(exactly = 0) { builder.addInstrumentation(any()) }
        assertThat(tracerCustomizers).isEmpty()
        assertThat(loggerCustomizers).isEmpty()
    }

    @Test
    fun `only registers the log processor when tracing is disabled`() {
        otelConfig.disableTracing()
        otelConfig.instrumentations { vitals { enabled(true) } }
        configure()

        assertThat(tracerCustomizers).isEmpty()
        assertThat(loggerCustomizers).hasSize(1)
    }

    @Test
    fun `only registers the span processor when logging is disabled`() {
        otelConfig.disableLogging()
        otelConfig.instrumentations { vitals { enabled(true) } }
        configure()

        assertThat(tracerCustomizers).hasSize(1)
        assertThat(loggerCustomizers).isEmpty()
    }

    @Test
    fun `stamps spans and log records once enabled, adding the log processor first`() {
        otelConfig.instrumentations { vitals { enabled(true) } }
        configure()

        verify { builder.addInstrumentation(any()) }
        // Creating a processor takes the first CPU sample.
        mockkStatic(SystemClock::class, Process::class)
        every { SystemClock.elapsedRealtimeNanos() } returns 0
        every { Process.getElapsedCpuTime() } returns 0
        val tracerProviderBuilder = mockk<SdkTracerProviderBuilder>(relaxed = true)
        tracerCustomizers.single()(tracerProviderBuilder, mockk())
        verify { tracerProviderBuilder.addSpanProcessor(any()) }
        val loggerProviderBuilder = mockk<SdkLoggerProviderBuilder>(relaxed = true)
        loggerCustomizers.single()(loggerProviderBuilder, mockk())
        verify { loggerProviderBuilder.addLogRecordProcessorFirst(any()) }
        verify(exactly = 0) { loggerProviderBuilder.addLogRecordProcessor(any()) }
        unmockkStatic(SystemClock::class, Process::class)
    }

    @Test
    fun `disabling turns off stamping`() {
        otelConfig.instrumentations {
            vitals {
                enabled(true)
                enabled(false)
            }
        }
        configure()

        verify(exactly = 0) { builder.addInstrumentation(any()) }
        assertThat(tracerCustomizers).isEmpty()
        assertThat(otelConfig.rumConfig.isSuppressed("vitals")).isTrue()
    }

    @Test
    fun `the last of suppressing and enabled wins`() {
        otelConfig.instrumentations {
            vitals { enabled(true) }
            suppressing("vitals")
        }
        assertThat(vitals.createInstrumentation()).isNull()

        otelConfig.instrumentations { vitals { enabled(true) } }
        assertThat(vitals.createInstrumentation()).isNotNull()
    }
}
