/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.features.diskbuffering.DiskBufferingConfig
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter
import io.opentelemetry.android.features.diskbuffering.scheduler.ScheduleEnablement
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.metrics.data.AggregationTemporality.CUMULATIVE
import io.opentelemetry.sdk.metrics.data.AggregationTemporality.DELTA
import io.opentelemetry.sdk.metrics.data.MetricData
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricExporter
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DiskMetricTemporalityTest {
    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    @get:Rule
    val folder = TemporaryFolder()

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        SignalFromDiskExporter.resetForTesting()
    }

    @Test
    fun preservesExporterTemporalityPerInstrument() {
        val exporter =
            InMemoryMetricExporter
                .builder()
                .setAggregationTemporalitySelector(AggregationTemporalitySelector.deltaPreferred())
                .build()
        val metrics = collectThroughDisk(exporter)

        assertThat(metrics.sums("counter")).containsExactly(DELTA to 5L, DELTA to 2L)
        assertThat(metrics.sums("once")).containsExactly(DELTA to 1L)
        assertThat(metrics.sums("upDown")).containsExactly(CUMULATIVE to 5L, CUMULATIVE to 7L)
    }

    @Test
    fun retainsDefaultCumulativeTemporality() {
        val metrics = collectThroughDisk(InMemoryMetricExporter.create())

        assertThat(metrics.sums("counter")).containsExactly(CUMULATIVE to 5L, CUMULATIVE to 7L)
        assertThat(metrics.sums("once")).containsExactly(CUMULATIVE to 1L, CUMULATIVE to 1L)
    }

    private fun List<MetricData>.sums(name: String) =
        filter { it.name == name }.map {
            val sum = it.longSumData
            sum.aggregationTemporality to sum.points.single().value
        }

    private fun collectThroughDisk(exporter: InMemoryMetricExporter): List<MetricData> {
        val config =
            OtelRumConfig()
                .disableInstrumentationDiscovery()
                .setDiskBufferingConfig(
                    DiskBufferingConfig(
                        enabled = true,
                        signalsBufferDir = folder.root,
                        maxFileAgeForWriteMillis = 10,
                        minFileAgeForReadMillis = 20,
                    ),
                )
        val initialized = CountDownLatch(1)
        val schedule =
            object : ScheduleEnablement {
                override fun enable() = initialized.countDown()
            }
        lateinit var provider: SdkMeterProvider
        val rum =
            RumBuilder
                .builder(ApplicationProvider.getApplicationContext<Application>(), config)
                .registerMetricExporterCustomizer { exporter }
                .addOtelReadyListener { provider = (it as OpenTelemetrySdk).sdkMeterProvider }
                .setExportScheduleEnablement(schedule)
                .build()
        try {
            // Scheduling starts after the metric exporter delegate has been installed.
            assertThat(initialized.await(5, TimeUnit.SECONDS)).isTrue()
            val meter = rum.openTelemetry.getMeter("test")
            val counter = meter.counterBuilder("counter").build()
            val upDown = meter.upDownCounterBuilder("upDown").build()
            meter.counterBuilder("once").build().add(1)
            for (value in listOf(5L, 2L)) {
                counter.add(value)
                upDown.add(value)
                assertThat(provider.forceFlush().join(5, TimeUnit.SECONDS).isSuccess).isTrue()
            }

            assertThat(exporter.finishedMetricItems).isEmpty()
            val reader = checkNotNull(SignalFromDiskExporter.get())
            await().untilAsserted {
                assertThat(reader.exportMetricsFromDisk()).isTrue()
                assertThat(exporter.finishedMetricItems.count { it.name == "counter" }).isEqualTo(2)
            }
            return exporter.finishedMetricItems
        } finally {
            rum.shutdown()
        }
    }
}
