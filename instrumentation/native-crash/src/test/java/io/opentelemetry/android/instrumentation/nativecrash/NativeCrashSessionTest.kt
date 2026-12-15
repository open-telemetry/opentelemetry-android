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

    private fun sdk(executor: Executor = Executor(tasks::addLast)) =
        NativeCrashInstrumentation({ storage }, executor, { _, _ -> true }, Runnable::run)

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
        val sdk = NativeCrashInstrumentation({ failed }, Runnable::run, { _, _ -> error("capture must stay off") }, Runnable::run)
        mockkStatic(Log::class) {
            every { Log.w(any(), any<String>()) } returns 0
            sdk.install(context, a.rum)
        }
        assertThat(a.observer).isNull()
        verify(exactly = 1) { failed.replayPreviousCrashes(any()) }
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

        override fun getSessionId() = id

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
