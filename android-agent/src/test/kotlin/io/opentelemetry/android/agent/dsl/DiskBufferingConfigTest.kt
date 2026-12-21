/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import io.opentelemetry.android.agent.FakeClock
import io.opentelemetry.android.agent.FakeInstrumentationLoader
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.features.diskbuffering.DiskBufferingConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.time.Duration.Companion.seconds

class DiskBufferingConfigTest {
    private lateinit var otelConfig: OpenTelemetryConfiguration

    @BeforeEach
    fun setUp() {
        otelConfig =
            OpenTelemetryConfiguration(
                instrumentationLoader = FakeInstrumentationLoader(),
                clock = FakeClock(),
            )
    }

    @Test
    fun testDefaults() {
        assertThat(otelConfig.diskBufferingConfig.enabled).isTrue()
        assertThat(otelConfig.rumConfig.getDiskBufferingConfig().enabled).isTrue()
    }

    @Test
    fun `dsl defaults match the core defaults`() {
        assertThat(otelConfig.rumConfig.getDiskBufferingConfig())
            .isEqualTo(DiskBufferingConfig.create(enabled = true))
    }

    @Test
    fun `dsl exposes the core defaults`() {
        val spec = otelConfig.diskBufferingConfig
        assertThat(spec.maxCacheSize).isEqualTo(10 * 1024 * 1024)
        assertThat(spec.exportPeriod).isEqualTo(10.seconds)
        assertThat(spec.maxBatchesPerSignal).isNull()
        assertThat(spec.telemetryStorageDir).isNull()
    }

    @Test
    fun `initializing the DSL preserves a batch limit set in core`() {
        val config = OtelRumConfig().apply { maxDiskExportBatchesPerSignal = 3 }
        val spec = DiskBufferingConfigurationSpec(config)

        assertThat(spec.maxBatchesPerSignal).isEqualTo(3)
        spec.maxBatchesPerSignal = null
        assertThat(config.maxDiskExportBatchesPerSignal).isNull()
    }

    @Test
    fun testOverride() {
        otelConfig.diskBuffering {
            enabled(false)
        }
        assertThat(otelConfig.diskBufferingConfig.enabled).isFalse()
        assertThat(otelConfig.rumConfig.getDiskBufferingConfig().enabled).isFalse()
    }

    @Test
    fun `applies every option to the rum config`() {
        val bufferDir = File("/tmp/otel-signals")
        otelConfig.diskBuffering {
            enabled(true)
            maxCacheSize = 5 * 1024 * 1024
            exportPeriod = 30.seconds
            maxBatchesPerSignal = 5
            telemetryStorageDir = bufferDir
        }

        assertThat(otelConfig.rumConfig.maxDiskExportBatchesPerSignal).isEqualTo(5)
        assertThat(otelConfig.rumConfig.getDiskBufferingConfig())
            .isEqualTo(
                DiskBufferingConfig.create(
                    enabled = true,
                    maxCacheSize = 5 * 1024 * 1024,
                    signalsBufferDir = bufferDir,
                    exportPeriodMillis = 30_000,
                ),
            )
    }

    @Test
    fun `re-entering the block keeps previously configured values`() {
        otelConfig.diskBuffering {
            maxCacheSize = 2048
        }
        otelConfig.diskBuffering {
            exportPeriod = 5.seconds
        }

        val config = otelConfig.rumConfig.getDiskBufferingConfig()
        assertThat(config.maxCacheSize).isEqualTo(2048)
        assertThat(config.exportPeriodMillis).isEqualTo(5_000)
    }

    @Test
    fun testDefaultFromRumConfig() {
        val diskBufferingConfig = DiskBufferingConfig.create(enabled = true)
        val rumConfig = OtelRumConfig()
        val otelConfig =
            OpenTelemetryConfiguration(
                rumConfig =
                    rumConfig.setDiskBufferingConfig(
                        diskBufferingConfig,
                    ),
                diskBufferingConfig = DiskBufferingConfigurationSpec(rumConfig),
                instrumentationLoader = FakeInstrumentationLoader(),
                clock = FakeClock(),
            )
        assertThat(otelConfig.diskBufferingConfig.enabled).isTrue()
        assertThat(otelConfig.rumConfig.getDiskBufferingConfig().enabled).isTrue()
    }
}
