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

    private val markers = mutableListOf<String>()
    private val handler =
        mockk<NativeSignalHandlerInstaller> {
            every { isInstalled } answers { markers.isNotEmpty() }
            every { prepare(any()) } returns true
            every { install(any(), any()) } answers {
                markers += secondArg<String?>().orEmpty()
                true
            }
            every { updateSession(any()) } answers { markers += firstArg<String>() }
        }

    private fun sdk(executor: Executor = Executor(tasks::addLast)) =
        NativeCrashInstrumentation({ storage }, executor, handler, Runnable::run)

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

        assertThat(markers.last()).isEqualTo("A-queued")
        first.uninstall(context, a.rum)
        assertThat(markers.last()).isEmpty()
        assertThat(a.observer).isNull()
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("A")
        sdk().install(context, b.rum)
        assertThat(markers.last()).isEqualTo("B")
        retained.onSessionStarted(session("A-late"), session("A"))
        assertThat(markers).doesNotContain("A-late")
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
        requireNotNull(b.observer).onSessionStarted(session("B-next"), session("B"))
        assertThat(markers.last()).isEqualTo("B-next")
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-next")
    }

    @Test
    fun `a replaced SDK cannot publish or clear the new session`() = assertHandoff(sdk(), sdk())

    @Test
    fun `reusing the same instrumentation protects the new session too`() {
        val shared = sdk()
        assertHandoff(shared, shared)
    }

    private fun assertHandoff(
        old: NativeCrashInstrumentation,
        replacement: NativeCrashInstrumentation,
    ) {
        val a = Sessions("A")
        val b = Sessions("B")
        old.install(context, a.rum)
        drain()
        val retained = requireNotNull(a.observer)
        replacement.install(context, b.rum)
        drain()

        retained.onSessionStarted(session("A-late"), session("A"))
        drain()
        assertThat(markers.last()).isEqualTo("B")
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B")
        old.uninstall(context, a.rum)
        assertThat(a.observer).isNull()
        assertThat(markers.last()).isEqualTo("B")
        requireNotNull(b.observer).onSessionStarted(session("B-next"), session("B"))
        assertThat(markers.last()).isEqualTo("B-next")
        drain()
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-next")

        replacement.uninstall(context, b.rum)
        assertThat(markers.last()).isEmpty()
        assertThat(b.observer).isNull()
    }

    @Test
    fun `shutting down while the replacement attaches clears the old native session`() {
        val old = sdk()
        val replacement = sdk()
        val a = Sessions("A")
        val b = Sessions("B")
        old.install(context, a.rum)
        drain()
        assertThat(markers.last()).isEqualTo("A")
        every { handler.isInstalled } answers {
            replacement.uninstall(context, b.rum)
            true
        }
        replacement.install(context, b.rum)
        requireNotNull(a.observer).onSessionStarted(session("A-next"), session("A"))
        drain()
        assertThat(markers.last()).isEmpty()
        old.uninstall(context, a.rum)
        assertThat(b.observer).isNull()
        assertThat(a.observer).isNull()
        assertThat(markers.last()).isEmpty()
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
            signalHandlerInstaller = { _, _ ->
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
                signalHandlerInstaller = { _, _ -> workers.add(Thread.currentThread()) },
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
        val previous = Sessions("previous")
        sdk().install(context, previous.rum)
        val a = Sessions("A")
        val first = sdk()
        first.install(context, a.rum)
        first.uninstall(context, a.rum)
        drain()
        assertThat(a.observer).isNull()
        assertThat(previous.observer).isNull()
        assertThat(markers).isEmpty()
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
        val sdk = NativeCrashInstrumentation({ failed }, Runnable::run, { _, _ -> error("capture must stay off") }, Runnable::run)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>()) } returns 0
            sdk.install(context, a.rum)
        }
        assertThat(a.observer).isNull()
        verify(exactly = 1) { failed.replayPreviousCrashes(any()) }
    }

    @Test
    fun `replacement setup picks up rotations before their notifications`() {
        markers += "previous SDK"
        val next = Sessions("B")
        sdk().install(context, next.rum)
        requireNotNull(next.observer).onSessionStarted(session("B1"), session("B"))
        val reads = listOf("B2", "B3").iterator()
        next.lookup = reads::next
        drain()
        assertThat(markers).containsSubsequence("B", "B1", "B2", "B3")
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B3")
    }

    @Test
    fun `a callback during the lookup never publishes its stale return value`() {
        markers += "previous SDK"
        val next = Sessions("B")
        sdk().install(context, next.rum)
        next.lookup = {
            requireNotNull(next.observer).onSessionStarted(session("B-new"), session("B"))
            "stale"
        }
        drain()
        assertThat(markers).doesNotContain("stale")
        assertThat(markers.last()).isEqualTo("B-new")
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("B-new")
    }

    @Test
    fun `a failed or blank lookup preserves the last observed session`() {
        val first = sdk()
        val cold = Sessions("fresh")
        cold.onRegistration = { cold.lookup = { " " } }
        first.install(context, cold.rum)
        drain()
        assertThat(markers.last()).isEqualTo("fresh")
        first.uninstall(context, cold.rum)

        val next = Sessions("initial")
        next.lookup = { error("session unavailable") }
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>(), any<Throwable>()) } returns 0
            sdk().install(context, next.rum)
            assertThat(markers.last()).isEmpty()
            requireNotNull(next.observer).onSessionStarted(session("rotated"), session("initial"))
            drain()
        }
        assertThat(markers.last()).isEqualTo("rotated")
        assertThat(storage.currentStore.readContext()?.sessionId).isEqualTo("rotated")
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
    fun `retiring during the setup lookup leaves the saved context alone`() {
        storage.currentStore.writeContext(NativeCrashContext("saved", null, null, null))
        val sdk = sdk(Runnable::run)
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
        verify(exactly = 0) { installer.install(any(), any()) }
    }

    @Test
    fun `encoding failure clears the native ID and the context write still runs`() {
        val store = storage.currentStore
        var nativeSession: ByteArray? = null
        val original = NativeCrashContext("expired", null, null, null)
        val observer = NativeCrashSessionObserver(store, original, Runnable::run)
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = { assertThat(Thread.holdsLock(observer)).isFalse() },
                configureCapture = { _, _, property -> true.also { nativeSession = property } },
            )
        assertThat(observer.installHandler(installer)).isTrue()
        assertThat(nativeSession).isNotNull()
        mockkStatic(::sessionMarkerProperty) {
            every { sessionMarkerProperty("replacement") } throws OutOfMemoryError("test")
            observer.onSessionStarted(session("replacement"), session("expired"))
        }
        assertThat(nativeSession).isNull()
        assertThat(store.readContext()).isEqualTo(original.copy(sessionId = "replacement"))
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
