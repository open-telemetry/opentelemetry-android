/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import android.os.Process
import io.mockk.every
import io.mockk.mockkStatic
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SystemProcessReaderTest {
    @TempDir
    lateinit var dir: File

    private fun rss(status: String?): Long? {
        val file = File(dir, if (status == null) "missing" else "status")
        status?.let { file.writeText(it) }
        return SystemProcessReader(file).residentSetSize()
    }

    @Test
    fun `converts CPU milliseconds to nanoseconds and omits unavailable CPU time`() {
        mockkStatic(Process::class) {
            every { Process.getElapsedCpuTime() } returns 7L andThen 0L
            val reader = SystemProcessReader()

            assertThat(reader.cpuTime()).isEqualTo(7_000_000L)
            assertThat(reader.cpuTime()).isNull()
        }
    }

    @Test
    fun `reads VmRSS in bytes`() {
        assertThat(rss("Name:\tdemo\nVmHWM:\t  230000 kB\nVmRSS:\t  225376 kB\nThreads:\t40\n")).isEqualTo(225_376L * 1024)
    }

    @Test
    fun `has no reading when VmRSS is missing, malformed or the file can't be read`() {
        assertThat(rss("Name:\tdemo\n")).isNull()
        assertThat(rss("VmRSS:\t  lots kB\n")).isNull()
        assertThat(rss("VmRSS:\t  225376 MB\n")).isNull()
        assertThat(rss("VmRSS: 123")).isNull()
        assertThat(rss("VmRSS: 0 kB")).isNull()
        assertThat(rss("VmRSS: -1 kB")).isNull()
        assertThat(rss(null)).isNull()
    }
}
