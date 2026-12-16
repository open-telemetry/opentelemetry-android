/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class CpuReadingTest {
    private val second = 1_000_000_000L

    @Test
    fun `divides used CPU time by elapsed time times processors`() {
        val reading = CpuReading.between(CpuSample(0, 0), CpuSample(2 * second, second), 4, 60 * second)

        assertThat(reading).isNotNull()
        assertThat(reading!!.usedTime).isEqualTo(1.0)
        assertThat(reading.availableTime).isEqualTo(8.0)
        assertThat(reading.utilization).isCloseTo(0.125, within(1e-9))
        assertThat(reading.processorCount).isEqualTo(4)
    }

    @Test
    fun `allows only one millisecond of CPU counter rounding at full utilization`() {
        val start = CpuSample(0, 0)
        val end = CpuSample(1_000_200_000, 4_001_000_000)
        val peak = CpuReading.between(start, end, 4, 60 * second)!!

        assertThat(peak.availableTime).isEqualTo(4.0008)
        assertThat(peak.usedTime).isEqualTo(peak.availableTime)
        assertThat(peak.utilization).isEqualTo(1.0)
        assertThat(CpuReading.between(start, CpuSample(second, 4_001_000_000), 4, 60 * second)).isNotNull()
        assertThat(CpuReading.between(start, CpuSample(second - 1, 4_001_000_000), 4, 60 * second)).isNull()
    }

    @Test
    fun `reports an idle window as zero`() {
        val reading = CpuReading.between(CpuSample(0, 5), CpuSample(second, 5), 4, 60 * second)

        assertThat(reading!!.utilization).isEqualTo(0.0)
    }

    @Test
    fun `drops windows it cannot trust`() {
        val max = 60 * second
        assertThat(CpuReading.between(null, CpuSample(second, 0), 4, max)).isNull()
        assertThat(CpuReading.between(CpuSample(0, 0), null, 4, max)).isNull()
        assertThat(CpuReading.between(CpuSample(0, 0), CpuSample(0, 0), 4, max)).isNull()
        assertThat(CpuReading.between(CpuSample(0, 10), CpuSample(second, 5), 4, max)).isNull()
        assertThat(CpuReading.between(CpuSample(0, 0), CpuSample(max + 1, 0), 4, max)).isNull()
        // More CPU time than the processors had, as when the count dropped mid-window.
        assertThat(CpuReading.between(CpuSample(0, 0), CpuSample(second, 3 * second), 2, max)).isNull()
        assertThat(CpuReading.between(CpuSample(0, 0), CpuSample(second, 0), 0, max)).isNull()
    }
}
