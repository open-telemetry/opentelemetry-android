/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.nativecrash

import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import io.opentelemetry.android.session.Session
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Properties

class NativeCrashSessionMarkerTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `missing update binding does not enable a handler that would retain its seed`() {
        val store = FileNativeCrashStore(tempDir)
        var installed = false
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = {},
                nativeInstall = { _, _, _ -> true.also { installed = true } },
                nativeUpdate = { _, _ -> throw UnsatisfiedLinkError("missing session update") },
            )
        mockkStatic(Log::class) {
            every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
            assertThat(installer.install(store.crashRecordPath, store.crashSnapshotPath, "seed")).isFalse()
        }
        assertThat(installed).isFalse()
    }

    @Test
    fun `encoding failure clears the native ID and the context write still runs`() {
        val store = mockk<NativeCrashStore>(relaxed = true)
        every { store.crashRecordPath } returns File(tempDir, "marker")
        every { store.crashSnapshotPath } returns File(tempDir, "snapshot")
        var nativeSession: ByteArray? = null
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = {},
                nativeInstall = { _, _, seed -> true.also { nativeSession = seed } },
                nativeUpdate = { property, verifyOnly -> if (!verifyOnly) nativeSession = property },
                encodeSession = { if (it == "replacement") throw OutOfMemoryError("test") else sessionMarkerProperty(it) },
            )
        val original = NativeCrashContext("expired", null, null, null)
        val observer = NativeCrashSessionObserver(store, original, Runnable::run)
        assertThat(observer.installHandler(installer, "expired")).isTrue()
        assertThat(nativeSession).isNotNull()
        observer.onSessionStarted(mockk<Session> { every { id } returns "replacement" }, mockk<Session>())
        assertThat(nativeSession).isNull()
        verify(exactly = 1) { store.writeContext(original.copy(sessionId = "replacement")) }
    }

    @Test
    fun `custom session marker is one bounded properties entry`() {
        fun read(id: String): String {
            val bytes = sessionMarkerProperty(id)
            assertThat(bytes.size).isLessThanOrEqualTo(4096)
            val properties = Properties().apply { bytes.inputStream().use { load(it) } }
            assertThat(properties.stringPropertyNames()).containsExactly("session.id")
            return properties.getProperty("session.id")
        }
        val custom = " \t\\\nsecond=value\r\u2603"
        assertThat(read(custom)).isEqualTo(custom)
        val exact = "x".repeat(4096 - "session.id=\n".length)
        assertThat(read(exact)).isEqualTo(exact)
        assertThat(read(exact + "x")).isEmpty()
        assertThat(read("\u2603".repeat(700))).isEmpty()
    }
}
