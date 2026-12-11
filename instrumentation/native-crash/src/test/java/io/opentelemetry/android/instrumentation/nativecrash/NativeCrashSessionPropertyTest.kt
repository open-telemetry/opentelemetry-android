/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.nativecrash

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.Properties

class NativeCrashSessionPropertyTest {
    private val maxAscii = "x".repeat(500)
    private val maxEscaped = "\u2603".repeat(83) + "xy"

    @Test
    fun `retains IDs at the encoded byte limit`() {
        for (id in listOf(maxAscii, maxEscaped)) {
            val property = sessionMarkerProperty(id)
            assertThat(property).hasSize(512)
            assertThat(decode(property)).isEqualTo(id)
        }
    }

    @Test
    fun `preserves custom characters when encoding a session ID`() {
        val id = " \t\\\nsecond=value\r\u2603\uD83D\uDE00"
        assertThat(decode(sessionMarkerProperty(id))).isEqualTo(id)
    }

    @Test
    fun `an unusable seed explicitly records an unknown session`() {
        for (id in listOf(null, " \t", maxAscii + "x", maxEscaped + "z")) {
            assertThat(sessionMarkerProperty(id).decodeToString()).isEqualTo("session.id=\n")
        }
    }

    private fun decode(property: ByteArray): String? = Properties().apply { load(property.inputStream()) }.getProperty("session.id")
}
