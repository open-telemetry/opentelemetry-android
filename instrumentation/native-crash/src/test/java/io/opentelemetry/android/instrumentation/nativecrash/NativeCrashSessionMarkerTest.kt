/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.nativecrash

import android.content.Context
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.session.Session
import io.opentelemetry.android.session.SessionObserver
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.android.session.SessionPublisher
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Properties

class NativeCrashSessionMarkerTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `retired SDK callbacks cannot replace the new SDK session`() {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val storage = NativeCrashStorage(tempDir)
        val tasks = ArrayDeque<Runnable>()
        var markerSession: String? = null
        val installer =
            object : NativeSignalHandlerInstaller {
                override fun install(
                    crashRecordPath: File,
                    crashSnapshotPath: File,
                    sessionId: String?,
                ): Boolean {
                    markerSession = sessionId
                    return true
                }

                override fun updateSession(sessionId: String) {
                    markerSession = sessionId
                }
            }
        val capture = NativeCrashCapture(tasks::addLast)
        val firstSdk = NativeCrashInstrumentation({ storage }, capture, installer, Runnable::run)
        val secondSdk = NativeCrashInstrumentation({ storage }, capture, installer, Runnable::run)
        val first = TestSessions("A")
        val second = TestSessions("B")
        val firstRum = rum(first)
        firstSdk.install(context, firstRum)
        tasks.removeFirst().run()
        val retained = requireNotNull(first.observer)
        val secondRum = rum(second)
        retained.onSessionStarted(session("A-queued"), session("A"))
        firstSdk.uninstall(context, firstRum)
        secondSdk.install(context, secondRum)
        assertThat(markerSession).isEqualTo("B")
        retained.onSessionStarted(session("A-late"), session("A-queued"))
        assertThat(markerSession).isEqualTo("B")
        val current = requireNotNull(second.observer)
        current.onSessionStarted(session("B-next"), session("B"))
        assertThat(markerSession).isEqualTo("B-next")
        firstSdk.uninstall(context, firstRum)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(first.observer).isNull()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-next")
        assertThat(markerSession).isEqualTo("B-next")
        secondSdk.uninstall(context, secondRum)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        current.onSessionStarted(session("B-late"), session("B-next"))
        assertThat(markerSession).isEmpty()
    }

    private fun rum(provider: SessionProvider): OpenTelemetryRum = mockk { every { sessionProvider } returns provider }

    @Test
    fun `a cold install retired during preparation cannot publish its seed`() {
        val capture = NativeCrashCapture(Runnable::run)
        val first = capture.begin(rum(TestSessions("A")))
        first.attachStore(FileNativeCrashStore(tempDir), NativeCrashContext("A", null, null, null))
        val installer = mockk<NativeSignalHandlerInstaller>()
        every { installer.prepare(any()) } answers {
            capture.begin(rum(TestSessions("B")))
            true
        }
        assertThat(first.installHandler(installer, "A")).isFalse()
        verify(exactly = 0) { installer.install(any(), any(), any()) }
    }

    @Test
    fun `a rotation during the replacement's initial read wins over a stale return value`() {
        val handler = mockk<NativeSignalHandlerInstaller>(relaxUnitFun = true)
        val observer = NativeCrashSessionObserver(executor = Runnable::run, handler = handler)
        val provider =
            SessionProvider {
                observer.onSessionStarted(session("B-next"), session("B"))
                "B"
            }
        observer.seed(provider)
        verify(exactly = 1) { handler.updateSession("B-next") }
        verify(exactly = 0) { handler.updateSession("B") }
    }

    @Test
    fun `a failing session lookup leaves the replacement unknown`() {
        val handler = mockk<NativeSignalHandlerInstaller>(relaxUnitFun = true)
        val observer = NativeCrashSessionObserver(executor = Runnable::run, handler = handler)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            observer.seed(SessionProvider { error("session unavailable") })
        }
        verify(exactly = 0) { handler.updateSession(any()) }
    }

    @Test
    fun `a failed second read does not erase a known seed or replace a newer successful read`() {
        val store = FileNativeCrashStore(tempDir)
        val context = NativeCrashContext(null, null, null, null)
        val handler = mockk<NativeSignalHandlerInstaller>(relaxUnitFun = true)
        every { handler.prepare(any()) } returns true
        every { handler.install(any(), any(), any()) } returns true
        val observer = NativeCrashSessionObserver(executor = Runnable::run, handler = handler)
        observer.seed(SessionProvider { "B" })
        observer.attachStore(store, context)
        assertThat(observer.installHandler(handler, null)).isTrue()
        verify(exactly = 1) { handler.install(any(), any(), "B") }
        assertThat(store.readContext()?.sessionId).isEqualTo("B")
        assertThat(observer.installHandler(handler, "B-newer")).isTrue()
        verify(exactly = 1) { handler.install(any(), any(), "B-newer") }
    }

    @Test
    fun `a provider that cannot unsubscribe does not prevent the next install`() {
        assertCanReplaceAfterRemovalFailure(UnsupportedOperationException())
    }

    @Test
    fun `older session libraries without removeObserver can hand over capture`() {
        assertCanReplaceAfterRemovalFailure(NoSuchMethodError("removeObserver"))
    }

    private fun assertCanReplaceAfterRemovalFailure(failure: Throwable) {
        val old =
            object : SessionProvider, SessionPublisher {
                override fun getSessionId(): String = "old"

                override fun addObserver(observer: SessionObserver) {}

                override fun removeObserver(observer: SessionObserver) = throw failure
            }
        val capture = NativeCrashCapture(Runnable::run)
        val oldRum = rum(old)
        val observer = capture.begin(oldRum)
        observer.subscribe(old)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            capture.end(oldRum)
        }
        assertThat(observer.active).isFalse()
        val next = TestSessions("next")
        val replacement = capture.begin(rum(next))
        replacement.subscribe(next)
        assertThat(next.observer).isSameAs(replacement)
    }

    private fun session(value: String): Session = mockk { every { id } returns value }

    private class TestSessions(
        private val value: String,
    ) : SessionProvider,
        SessionPublisher {
        var observer: SessionObserver? = null

        override fun getSessionId(): String = value

        override fun addObserver(observer: SessionObserver) {
            this.observer = observer
        }

        override fun removeObserver(observer: SessionObserver) {
            if (this.observer === observer) this.observer = null
        }
    }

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
            assertThat(installer.prepare(store.crashRecordPath)).isFalse()
        }
        assertThat(installed).isFalse()
    }

    @Test
    fun `encoding failure clears the native ID and the context write still runs`() {
        val store = mockk<NativeCrashStore>(relaxed = true)
        every { store.crashRecordPath } returns File(tempDir, "marker")
        every { store.crashSnapshotPath } returns File(tempDir, "snapshot")
        var nativeSession: ByteArray? = null
        val original = NativeCrashContext("expired", null, null, null)
        val observer = NativeCrashSessionObserver(store, original, Runnable::run)
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = { assertThat(Thread.holdsLock(observer)).isFalse() },
                nativeInstall = { _, _, seed -> true.also { nativeSession = seed } },
                nativeUpdate = { property, verifyOnly -> if (!verifyOnly) nativeSession = property },
                encodeSession = { if (it == "replacement") throw OutOfMemoryError("test") else sessionMarkerProperty(it) },
            )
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
