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
        val installer = NativeSignalHandlerInstaller { _, _ -> true }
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
        val sdk = NativeCrashInstrumentation({ storage }, NativeCrashCapture(tasks::addLast), { _, _ -> true }, Runnable::run)
        val old = rum(TestSessions("A"))
        sdk.install(context, old)
        tasks.removeFirst().run()
        sdk.uninstall(context, old)
        val next = TestSessions("B")
        sdk.install(context, rum(next))
        beforeSetup(next)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo(expected)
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
    fun `a failed lookup does not discard a previously observed ID`() {
        val observer = NativeCrashSessionObserver(executor = Runnable::run)
        observer.readSession(SessionProvider { "B" })
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            observer.readSession(SessionProvider { error("session unavailable") })
        }
        val store = FileNativeCrashStore(tempDir)
        observer.attachStore(store, NativeCrashContext(null, null, null, null))
        assertThat(store.readContext()?.sessionId).isEqualTo("B")
    }

    @Test
    fun `retiring during the setup lookup leaves the saved context alone`() {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        val storage = NativeCrashStorage(tempDir)
        storage.currentStore.writeContext(NativeCrashContext("saved", null, null, null))
        val sdk = NativeCrashInstrumentation({ storage }, NativeCrashCapture(Runnable::run), { _, _ -> true }, Runnable::run)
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
        verify(exactly = 0) { installer.install(any(), any()) }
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
