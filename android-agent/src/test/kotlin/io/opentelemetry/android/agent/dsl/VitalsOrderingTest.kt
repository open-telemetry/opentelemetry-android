/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockkStatic
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.RumBuilder
import io.opentelemetry.android.agent.FakeInstrumentationLoader
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer
import io.opentelemetry.android.instrumentation.vitals.VitalsInstrumentation
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.doubleKey
import io.opentelemetry.api.common.AttributeKey.longKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@OptIn(Incubating::class)
@RunWith(AndroidJUnit4::class)
class VitalsOrderingTest {
    private val logs = InMemoryLogRecordExporter.create()
    private val spans = InMemorySpanExporter.create()
    private val used = doubleKey("process.cpu.used_time")
    private val available = doubleKey("process.cpu.available_time")
    private val utilization = doubleKey("process.cpu.utilization")

    private var globals = Attributes.empty()

    @Test
    fun `session id takes priority over vitals when a log is nearly full`() {
        withVitals { sdk ->
            val log = sdk.logsBridge.get("test").logRecordBuilder()
            repeat(125) { log.setAttribute(stringKey("key$it"), "value") }
            log.emit()

            val attributes = logs.finishedLogRecordItems.single().attributes
            assertThat(attributes.get(stringKey("session.id"))).isEqualTo("current")
            assertThat(attributes.get(utilization)).isNotNull()
        }
    }

    @Test
    fun `each span and log respects the current global CPU attributes`() {
        withVitals { sdk ->
            for (value in listOf(Attributes.of(used, 9.0), Attributes.empty())) {
                globals = value
                sdk.logsBridge
                    .get("test")
                    .logRecordBuilder()
                    .emit()
                sdk
                    .getTracer("test")
                    .spanBuilder("test")
                    .startSpan()
                    .end()
            }
            for (records in listOf(logs.finishedLogRecordItems.map { it.attributes }, spans.finishedSpanItems.map { it.attributes })) {
                val (preset, measured) = records
                assertThat(preset.get(used)).isEqualTo(9.0)
                assertThat(preset.get(available)).isNull()
                assertThat(preset.get(utilization)).isNull()
                assertThat(measured.get(used)).isEqualTo(0.0)
                assertThat(measured.get(available)).isPositive()
                assertThat(measured.get(utilization)).isEqualTo(0.0)
            }
        }
    }

    @Test
    fun `suppressing a manually registered instrumentation skips both processors`() {
        withVitals(suppressManualVitals = true) { sdk ->
            sdk.logsBridge
                .get("test")
                .logRecordBuilder()
                .emit()
            sdk
                .getTracer("test")
                .spanBuilder("test")
                .startSpan()
                .end()

            val log = logs.finishedLogRecordItems.single()
            val span = spans.finishedSpanItems.single()
            assertThat(log.attributes.get(utilization)).isNull()
            assertThat(span.attributes.get(utilization)).isNull()
        }
    }

    @Test
    fun `global attributes cannot replace or fill in periodic readings`() {
        val memory = longKey("process.memory.usage")
        val basis = stringKey("process.memory.basis")
        val count = longKey("process.cpu.count")
        val other = stringKey("other")
        globals =
            Attributes
                .builder()
                .put(used, 9.0)
                .put(available, 8.0)
                .put(utilization, 0.9)
                .put(count, 7L)
                .put(memory, 999L)
                .put(basis, "other")
                .put(other, "keep")
                .build()

        withVitals { sdk ->
            val logger = sdk.logsBridge.get("io.opentelemetry.vitals")
            val cpu = Attributes.of(used, 0.0, available, 4.0, utilization, 0.0, count, 4L)
            val rss = Attributes.of(memory, 123L, basis, "rss")
            for (sample in listOf(cpu, rss, cpu.toBuilder().putAll(rss).build())) {
                logger
                    .logRecordBuilder()
                    .setEventName("app.vitals")
                    .setAllAttributes(sample)
                    .emit()
                val attributes = logs.finishedLogRecordItems.last().attributes
                for (key in listOf(used, available, utilization, count, memory, basis)) {
                    assertThat(attributes.get(key)).isEqualTo(sample.get(key))
                }
                assertThat(attributes.get(other)).isEqualTo("keep")
            }
            sdk.logsBridge
                .get("other")
                .logRecordBuilder()
                .setEventName("app.vitals")
                .emit()
            assertThat(
                logs.finishedLogRecordItems
                    .last()
                    .attributes
                    .get(used),
            ).isEqualTo(9.0)
        }
    }

    private fun withVitals(
        suppressManualVitals: Boolean = false,
        test: (OpenTelemetry) -> Unit,
    ) {
        val cfg = OpenTelemetryConfiguration(instrumentationLoader = FakeInstrumentationLoader())
        val config =
            cfg.rumConfig
                .disableNetworkAttributes()
                .disableScreenAttributes()
                .disableInstrumentationDiscovery()
                .setMetricsDisabled()
        config.setGlobalAttributes { globals }
        cfg.instrumentations { vitals { enabled(true) } }
        val builder = RumBuilder.builder(RuntimeEnvironment.getApplication(), config).setSessionProvider(SessionProvider { "current" })
        mockkStatic(Process::class) {
            every { Process.getElapsedCpuTime() } returns 100L
            if (suppressManualVitals) {
                val vitals = VitalsInstrumentation()
                builder.addInstrumentation(vitals, vitals.createSpanProcessor(), vitals.createLogRecordProcessor())
                config.suppressInstrumentation("vitals")
            } else {
                OpenTelemetryRumInitializer.configureVitals(builder, cfg, config)
            }
            builder.registerLoggerProviderCustomizer { b, _ -> b.addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)) }
            builder.registerTracerProviderCustomizer { b, _ -> b.addSpanProcessor(SimpleSpanProcessor.create(spans)) }
            val rum = builder.build()
            try {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
                test(rum.openTelemetry)
            } finally {
                rum.shutdown()
            }
        }
    }
}
