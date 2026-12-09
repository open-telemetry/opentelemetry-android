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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class NativeCrashSessionTest {
    @TempDir
    lateinit var tempDir: File
    private val context = mockk<Context>(relaxed = true).also { every { it.applicationContext } returns it }
    private val storage by lazy { NativeCrashStorage(tempDir) }
    private val tasks = ArrayDeque<Runnable>()

    private fun sdk(executor: Executor = Executor(tasks::addLast)) =
        NativeCrashInstrumentation({ storage }, executor, { _, _, _ -> true }, Runnable::run)

    private fun drain() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }

    @Test
    fun `uninstall detaches the observer before returning and drops old callbacks`() {
        val first = sdk()
        val a = Sessions("A")
        val b = Sessions("B")
        first.install(context, a.rum)
        drain()
        val retained = requireNotNull(a.observer)
        retained.onSessionStarted(session("A-queued"), session("A"))

        first.uninstall(context, a.rum)
        assertThat(a.observer).isNull()
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("A")
        sdk().install(context, b.rum)
        drain()
        retained.onSessionStarted(session("A-late"), session("A"))
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
        requireNotNull(b.observer).onSessionStarted(session("B-next"), session("B"))
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-next")
    }

    @Test
    fun `the next install waits for an old context write already in progress`() {
        val disk = storage.currentStore
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val installedA = CountDownLatch(1)
        val installedB = CountDownLatch(1)
        val blockingStore =
            object : NativeCrashStore by disk {
                override fun writeContext(context: NativeCrashContext): Boolean {
                    if (context.sessionId == "A-writing") {
                        writing.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                    return disk.writeContext(context)
                }
            }
        val aStorage = mockk<NativeCrashStorage>(relaxed = true) { every { currentStore } returns blockingStore }

        fun create(
            store: NativeCrashStorage,
            installed: CountDownLatch,
        ) = NativeCrashInstrumentation(
            storageFactory = { store },
            signalHandlerInstaller = { _, _, _ ->
                installed.countDown()
                true
            },
            replayExecutor = Runnable::run,
        )
        val first = create(aStorage, installedA)
        val a = Sessions("A")
        first.install(context, a.rum)
        try {
            assertThat(installedA.await(5, TimeUnit.SECONDS)).isTrue()
            requireNotNull(a.observer).onSessionStarted(session("A-writing"), session("A"))
            assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue()
            first.uninstall(context, a.rum)
            create(storage, installedB).install(context, Sessions("B").rum)
            assertThat(installedB.await(250, TimeUnit.MILLISECONDS)).isFalse()
        } finally {
            release.countDown()
        }
        assertThat(installedB.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(disk.readContext()?.sessionId).isEqualTo("B")
    }

    @Test
    fun `capture and replay workers exit when idle and can restart`() {
        val workers = LinkedBlockingQueue<Thread>()
        val disk = storage.currentStore
        val testStorage =
            mockk<NativeCrashStorage> {
                every { currentStore } returns disk
                every { replayPreviousCrashes(any()) } answers { workers += Thread.currentThread() }
            }
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = { testStorage },
                signalHandlerInstaller = { _, _, _ -> workers.add(Thread.currentThread()) },
            )

        for (id in listOf("A", "B")) {
            val rum = Sessions(id).rum
            instrumentation.install(context, rum)
            val capture = requireNotNull(workers.poll(5, TimeUnit.SECONDS))
            val replay = requireNotNull(workers.poll(5, TimeUnit.SECONDS))
            instrumentation.uninstall(context, rum)

            assertThat(capture).isNotSameAs(replay)
            val observed = listOf(capture, replay)
            observed.forEach { it.join(TimeUnit.SECONDS.toMillis(5)) }
            assertThat(observed.filter(Thread::isAlive)).isEmpty()
            assertThat(disk.readContext()?.sessionId).isEqualTo(id)
        }
    }

    @Test
    fun `uninstall before background setup never subscribes`() {
        val a = Sessions("A")
        val first = sdk()
        first.install(context, a.rum)
        first.uninstall(context, a.rum)
        drain()
        assertThat(a.observer).isNull()
        assertThat(storage.currentStore.readContext()).isNull()
    }

    @Test
    fun `uninstall during registration detaches when addObserver returns`() {
        val first = sdk(Runnable::run)
        val a = Sessions("A")
        a.onRegistration = { first.uninstall(context, a.rum) }
        first.install(context, a.rum)
        assertThat(a.observer).isNull()
    }

    @Test
    fun `an older publisher can keep the observer but cannot change the session after shutdown`() {
        val first = sdk()
        val a = Sessions("A", removable = false)
        first.install(context, a.rum)
        drain()
        first.uninstall(context, a.rum)
        sdk().install(context, Sessions("B").rum)
        drain()
        requireNotNull(a.observer).onSessionStarted(session("late"), session("A"))
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
    }

    @Test
    fun `failed context persistence leaves no observer and still checks previous crashes`() {
        val failed = mockk<NativeCrashStorage>(relaxed = true)
        every { failed.currentStore.writeContext(any()) } returns false
        val a = Sessions("A")
        val sdk = NativeCrashInstrumentation({ failed }, Runnable::run, { _, _, _ -> error("capture must stay off") }, Runnable::run)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>()) } returns 0
            sdk.install(context, a.rum)
        }
        assertThat(a.observer).isNull()
        verify(exactly = 1) { failed.replayPreviousCrashes(any()) }
    }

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
        beforeSetup: (Sessions) -> Unit,
    ) {
        var marker: String? = null
        val installer =
            object : NativeSignalHandlerInstaller {
                override val isInstalled: Boolean get() = marker != null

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

        fun newSdk() = NativeCrashInstrumentation({ storage }, tasks::addLast, installer, Runnable::run)
        val firstSdk = newSdk()
        val first = Sessions("A")
        val old = first.rum
        firstSdk.install(context, old)
        tasks.removeFirst().run()
        val retained = requireNotNull(first.observer)
        firstSdk.uninstall(context, old)
        assertThat(marker).isEmpty()
        val next = Sessions("B")
        val replacement = next.rum
        val sdk = newSdk()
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
        val sdk = NativeCrashInstrumentation({ storage }, Runnable::run, { _, _, _ -> true }, Runnable::run)
        val sessions = Sessions("A")
        val rum = sessions.rum
        sessions.lookup = {
            sdk.uninstall(context, rum)
            "A"
        }
        sdk.install(context, rum)
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("saved")
    }

    @Test
    fun `a cold install retired during preparation cannot install the handler`() {
        val first = NativeCrashSessionObserver(executor = Runnable::run)
        first.attachStore(FileNativeCrashStore(tempDir), NativeCrashContext("A", null, null, null))
        val installer = mockk<NativeSignalHandlerInstaller>()
        every { installer.prepare(any()) } answers {
            first.stop()
            true
        }
        assertThat(first.installHandler(installer)).isFalse()
        verify(exactly = 0) { installer.install(any(), any(), any()) }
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

    private fun session(id: String): Session = mockk { every { this@mockk.id } returns id }

    private class Sessions(
        private val id: String,
        private val removable: Boolean = true,
    ) : SessionProvider,
        SessionPublisher {
        val rum: OpenTelemetryRum = mockk { every { sessionProvider } returns this@Sessions }

        @Volatile var observer: SessionObserver? = null
        var onRegistration: () -> Unit = {}

        var lookup = { id }

        override fun getSessionId(): String = lookup()

        override fun addObserver(observer: SessionObserver) {
            this.observer = observer
            onRegistration()
        }

        override fun removeObserver(observer: SessionObserver) {
            if (!removable) throw NoSuchMethodError("removeObserver")
            if (this.observer === observer) this.observer = null
        }
    }
}
