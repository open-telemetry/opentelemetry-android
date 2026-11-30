/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.crash

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions
import org.junit.jupiter.api.Test
import java.io.File

internal class RuntimeDetailsExtractorTest {
    @Test
    fun shouldCollectRuntimeDetails() {
        val file =
            mockk<File>(relaxed = true) {
                every { freeSpace } returns 4200L
            }
        val context =
            mockk<Context>(relaxed = true) {
                every { filesDir } returns file
            }
        val intent =
            mockk<Intent>(relaxed = true) {
                every { getIntExtra(BatteryManager.EXTRA_LEVEL, -1) } returns 690
                every { getIntExtra(BatteryManager.EXTRA_SCALE, -1) } returns 1000
            }

        val details: RuntimeDetailsExtractor = RuntimeDetailsExtractor.create(context)
        details.onReceive(context, intent)

        val attributes = Attributes.builder()
        val crashDetails = CrashDetails(Thread.currentThread(), NullPointerException())
        attributes.putAll(
            details.extract(
                io.opentelemetry.context.Context
                    .root(),
                crashDetails,
            ),
        )
        OpenTelemetryAssertions
            .assertThat(attributes.build())
            .hasSize(3)
            .containsEntry(RuntimeDetailsExtractor.STORAGE_SPACE_FREE_KEY, 4200L)
            .containsKey(RuntimeDetailsExtractor.HEAP_FREE_KEY)
            .containsEntry(RuntimeDetailsExtractor.BATTERY_PERCENT_KEY, 69.0)
    }

    @Test
    fun shouldUnregisterReceiver() {
        val context = mockk<Context>(relaxed = true)
        val details = RuntimeDetailsExtractor.create(context)

        details.unregister(context)

        verify(exactly = 1) { context.unregisterReceiver(details) }
    }

    @Test
    fun shouldHandleUnregisterWhenNotRegisteredOrThrows() {
        val context = mockk<Context>(relaxed = true)
        val details = RuntimeDetailsExtractor(File("/tmp"))
        every { context.unregisterReceiver(any()) } throws IllegalArgumentException("Receiver not registered")

        // Should not throw
        details.unregister(context)

        verify(exactly = 1) { context.unregisterReceiver(details) }
    }

    @Test
    fun shouldOmitBatteryPercentWhenExtrasMissingOrInvalid() {
        val context = mockk<Context>(relaxed = true)
        val details = RuntimeDetailsExtractor(File("/tmp"))
        val crashDetails = CrashDetails(Thread.currentThread(), NullPointerException())

        val validIntent =
            mockk<Intent> {
                every { getIntExtra(BatteryManager.EXTRA_LEVEL, -1) } returns 50
                every { getIntExtra(BatteryManager.EXTRA_SCALE, -1) } returns 100
            }
        details.onReceive(context, validIntent)
        val validAttrs =
            details.extract(
                io.opentelemetry.context.Context
                    .root(),
                crashDetails,
            )
        OpenTelemetryAssertions
            .assertThat(validAttrs)
            .containsEntry(RuntimeDetailsExtractor.BATTERY_PERCENT_KEY, 50.0)

        val invalidCases =
            listOf(
                -1 to -1,
                -1 to 100,
                50 to 0,
                50 to -10,
            )
        for ((level, scale) in invalidCases) {
            val invalidIntent =
                mockk<Intent> {
                    every { getIntExtra(BatteryManager.EXTRA_LEVEL, -1) } returns level
                    every { getIntExtra(BatteryManager.EXTRA_SCALE, -1) } returns scale
                }
            details.onReceive(context, invalidIntent)
            val attrs =
                details.extract(
                    io.opentelemetry.context.Context
                        .root(),
                    crashDetails,
                )
            OpenTelemetryAssertions
                .assertThat(attrs)
                .doesNotContainKey(RuntimeDetailsExtractor.BATTERY_PERCENT_KEY)
        }
    }
}
