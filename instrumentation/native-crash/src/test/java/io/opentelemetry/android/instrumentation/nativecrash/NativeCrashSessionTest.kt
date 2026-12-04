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

class NativeCrashSessionTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `queued and late callbacks from A cannot overwrite B's saved session`() {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val storage = NativeCrashStorage(tempDir)
        val tasks = ArrayDeque<Runnable>()
        val capture = NativeCrashCapture(tasks::addLast)
        val installer = NativeSignalHandlerInstaller { _, _, _ -> true }
        val firstSdk = NativeCrashInstrumentation({ storage }, capture, installer, Runnable::run)
        val secondSdk = NativeCrashInstrumentation({ storage }, capture, installer, Runnable::run)
        val first = TestSessions("A")
        val second = TestSessions("B")
        val firstRum = rum(first)
        val secondRum = rum(second)
        firstSdk.install(context, firstRum)
        tasks.removeFirst().run()
        val retained = requireNotNull(first.observer)
        retained.onSessionStarted(session("A-queued"), session("A"))
        secondSdk.install(context, secondRum)
        firstSdk.uninstall(context, firstRum)
        tasks.removeFirst().run()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("A")
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(first.observer).isNull()
        retained.onSessionStarted(session("A-late"), session("A"))
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
        val current = requireNotNull(second.observer)
        current.onSessionStarted(session("B-next"), session("B"))
        tasks.removeFirst().run()
        secondSdk.uninstall(context, secondRum)
        current.onSessionStarted(session("B-late"), session("B-next"))
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(second.observer).isNull()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-next")
    }

    private fun rum(provider: SessionProvider): OpenTelemetryRum = mockk { every { sessionProvider } returns provider }

    @Test
    fun `a replacement saves a newer lookup before its notification arrives`() {
        checkReplacementSetup("B2") { next ->
            requireNotNull(next.observer).onSessionStarted(session("B1"), session("B"))
            next.lookup = { "B2" }
        }
    }

    @Test
    fun `a rotation first seen at the final lookup updates the marker and the saved context`() {
        checkReplacementSetup("B2") { next ->
            val reads = listOf("B1", "B2").iterator()
            next.lookup = reads::next
        }
    }

    @Test
    fun `a callback during the replacement lookup wins over its return value`() {
        checkReplacementSetup("B3") { next ->
            next.lookup = {
                requireNotNull(next.observer).onSessionStarted(session("B3"), session("B2"))
                "B2"
            }
        }
    }

    @Test
    fun `an unavailable setup lookup keeps the last callback`() {
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            for (id in listOf(null, "", " \t")) {
                checkReplacementSetup("B1") { next ->
                    requireNotNull(next.observer).onSessionStarted(session("B1"), session("B"))
                    next.lookup = { id ?: error("session unavailable") }
                }
            }
        }
    }

    private fun checkReplacementSetup(
        expected: String,
        beforeSetup: (TestSessions) -> Unit,
    ) {
        val tasks = ArrayDeque<Runnable>()
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val storage = NativeCrashStorage(tempDir)
        var marker: String? = null
        val installer =
            object : NativeSignalHandlerInstaller {
                override fun install(
                    crashRecordPath: File,
                    crashSnapshotPath: File,
                    sessionId: String?,
                ): Boolean {
                    marker = sessionId
                    return true
                }

                override fun updateSession(sessionId: String) {
                    marker = sessionId
                }
            }
        val sdk = NativeCrashInstrumentation({ storage }, NativeCrashCapture(tasks::addLast), installer, Runnable::run)
        val first = TestSessions("A")
        val old = rum(first)
        sdk.install(context, old)
        tasks.removeFirst().run()
        val retained = requireNotNull(first.observer)
        sdk.uninstall(context, old)
        assertThat(marker).isEmpty()
        val next = TestSessions("B")
        val replacement = rum(next)
        sdk.install(context, replacement)
        assertThat(marker).isEqualTo("B")
        retained.onSessionStarted(session("A-late"), session("A"))
        assertThat(marker).isEqualTo("B")
        beforeSetup(next)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(marker).isEqualTo(expected)
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo(expected)
        sdk.uninstall(context, replacement)
        assertThat(marker).isEmpty()
    }

    @Test
    fun `a callback after the lookup is saved when the store attaches`() {
        val store = FileNativeCrashStore(tempDir)
        val observer = NativeCrashSessionObserver(executor = Runnable::run)
        val id = observer.readSession(SessionProvider { "B" })
        observer.onSessionStarted(session("B-next"), session("B"))
        observer.attachStore(store, NativeCrashContext(id, null, null, null))
        assertThat(store.readContext()?.sessionId).isEqualTo("B-next")
    }

    @Test
    fun `a lookup that races a callback never publishes the stale ID`() {
        val handler = mockk<NativeSignalHandlerInstaller>(relaxUnitFun = true)
        val observer = NativeCrashSessionObserver(executor = Runnable::run, handler = handler)
        observer.readSession(
            SessionProvider {
                observer.onSessionStarted(session("B-next"), session("B"))
                "B"
            },
        )
        verify(exactly = 1) { handler.updateSession("B-next") }
        verify(exactly = 0) { handler.updateSession("B") }
    }

    @Test
    fun `a failed lookup does not discard a previously observed ID`() {
        val handler = mockk<NativeSignalHandlerInstaller>(relaxUnitFun = true)
        every { handler.prepare(any()) } returns true
        every { handler.install(any(), any(), any()) } returns true
        val observer = NativeCrashSessionObserver(executor = Runnable::run, handler = handler)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            observer.readSession(SessionProvider { error("session unavailable") })
            verify(exactly = 0) { handler.updateSession(any()) }
            observer.readSession(SessionProvider { "B" })
            observer.readSession(SessionProvider { error("session unavailable") })
        }
        val store = FileNativeCrashStore(tempDir)
        observer.attachStore(store, NativeCrashContext(null, null, null, null))
        assertThat(store.readContext()?.sessionId).isEqualTo("B")
        assertThat(observer.installHandler(handler)).isTrue()
        verify { handler.install(any(), any(), "B") }
        observer.readSession(SessionProvider { "B-newer" })
        assertThat(observer.installHandler(handler)).isTrue()
        verify { handler.install(any(), any(), "B-newer") }
    }

    @Test
    fun `a failed final read uses the latest context read on cold install and restart`() {
        val handler = mockk<NativeSignalHandlerInstaller>()
        every { handler.prepare(any()) } returns true
        every { handler.install(any(), any(), any()) } returns true
        for (early in listOf(null, "early")) {
            val observer = NativeCrashSessionObserver(executor = Runnable::run)
            early?.let { observer.readSession(SessionProvider { it }) }
            val fresh = observer.readSession(SessionProvider { "fresh" })
            observer.attachStore(FileNativeCrashStore(tempDir), NativeCrashContext(fresh, null, null, null))
            observer.readSession(SessionProvider { " " })
            assertThat(observer.installHandler(handler)).isTrue()
        }
        verify(exactly = 2) { handler.install(any(), any(), "fresh") }
    }

    @Test
    fun `retiring during the setup lookup leaves the saved context alone`() {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val storage = NativeCrashStorage(tempDir)
        storage.currentStore.writeContext(NativeCrashContext("saved", null, null, null))
        val sdk = NativeCrashInstrumentation({ storage }, NativeCrashCapture(Runnable::run), { _, _, _ -> true }, Runnable::run)
        val sessions = TestSessions("A")
        val rum = rum(sessions)
        sessions.lookup = {
            sdk.uninstall(context, rum)
            "A"
        }
        sdk.install(context, rum)
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("saved")
    }

    @Test
    fun `a cold install retired during preparation cannot install the handler`() {
        val capture = NativeCrashCapture(Runnable::run)
        val first = capture.begin(rum(TestSessions("A")))
        first.attachStore(FileNativeCrashStore(tempDir), NativeCrashContext("A", null, null, null))
        val installer = mockk<NativeSignalHandlerInstaller>()
        every { installer.prepare(any()) } answers {
            capture.begin(rum(TestSessions("B")))
            true
        }
        assertThat(first.installHandler(installer)).isFalse()
        verify(exactly = 0) { installer.install(any(), any(), any()) }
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
        assertThat(observer.installHandler(installer)).isTrue()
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
        assertThat(read(" \t")).isEmpty()
        val exact = "x".repeat(4096 - "session.id=\n".length)
        assertThat(read(exact)).isEqualTo(exact)
        assertThat(read(exact + "x")).isEmpty()
        assertThat(read("\u2603".repeat(700))).isEmpty()
    }

    private fun session(value: String): Session = mockk { every { id } returns value }

    private class TestSessions(
        value: String,
    ) : SessionProvider,
        SessionPublisher {
        var observer: SessionObserver? = null
        var lookup = { value }

        override fun getSessionId(): String = lookup()

        override fun addObserver(observer: SessionObserver) {
            this.observer = observer
        }

        override fun removeObserver(observer: SessionObserver) {
            if (this.observer === observer) this.observer = null
        }
    }
}
