/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.nativecrash

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.Log
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.session.Session
import io.opentelemetry.android.session.SessionObserver
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.android.session.SessionPublisher
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_MESSAGE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_TYPE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.OsAttributes.OS_NAME
import io.opentelemetry.kotlin.semconv.OsAttributes.OS_VERSION
import io.opentelemetry.kotlin.semconv.ServiceAttributes.SERVICE_VERSION
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.time.Instant
import java.util.Properties

class NativeCrashReporterTest {
    @TempDir
    lateinit var tempDir: File

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
        mockkStatic(ParcelFileDescriptor::class)
        mockkStatic(Os::class)
        val directoryHandle = mockk<ParcelFileDescriptor>(relaxed = true)
        every { directoryHandle.fileDescriptor } returns mockk<FileDescriptor>()
        every { ParcelFileDescriptor.open(any(), ParcelFileDescriptor.MODE_READ_ONLY) } returns directoryHandle
        justRun { Os.fsync(any()) }
    }

    @AfterEach
    fun cleanup() {
        otelTesting.clearLogRecords()
        unmockkStatic(Log::class)
        unmockkStatic(ParcelFileDescriptor::class)
        unmockkStatic(Os::class)
    }

    @Test
    fun `has a stable instrumentation name`() {
        assertThat(NativeCrashInstrumentation().name).isEqualTo("native-crash")
    }

    @Test
    fun `installs capture before replay without replacing the previous context`() = checkCaptureBeforeReplay(false)

    @Test
    fun `queued replay leaves the previous crash for the replacement SDK`() = checkCaptureBeforeReplay(true)

    private fun checkCaptureBeforeReplay(restartBeforeReplay: Boolean) {
        val storage = NativeCrashStorage(tempDir)
        val store = storage.currentStore
        val previousStore = FileNativeCrashStore(tempDir)
        writeMarker(signalNumber = 11, timestampNanos = 1_783_598_400_000_000_000L)
        writeContext(crashContext("crashed"))
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        var queuedTask: Runnable? = null
        var queuedReplay: Runnable? = null
        var storeCreated = false
        var signalHandlerInstalled = false
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = {
                    storeCreated = true
                    storage
                },
                capture = NativeCrashCapture { task -> queuedTask = task },
                replayExecutor = { task -> queuedReplay = task },
                signalHandlerInstaller = { markerPath, snapshotPath, _ ->
                    assertThat(markerPath).isEqualTo(store.crashRecordPath)
                    assertThat(snapshotPath).isEqualTo(store.crashSnapshotPath)
                    assertThat(store.readCrashRecord()).isNull()
                    assertThat(store.readContext()?.sessionId).isEqualTo("current-session")
                    assertThat(previousStore.readContext()?.sessionId).isEqualTo("crashed-session")
                    assertThat(otelTesting.logRecords).isEmpty()
                    signalHandlerInstalled = true
                    true
                },
            )

        val firstRum = fakeRum()
        instrumentation.install(context, firstRum)

        assertThat(storeCreated).isFalse()
        assertThat(signalHandlerInstalled).isFalse()
        assertThat(previousStore.readCrashRecord()).isNotNull()
        assertThat(queuedTask).isNotNull()

        queuedTask!!.run()

        assertThat(storeCreated).isTrue()
        assertThat(signalHandlerInstalled).isTrue()
        if (restartBeforeReplay) {
            instrumentation.uninstall(context, firstRum)
            queuedReplay!!.run()
            assertThat(previousStore.readCrashRecord()).isNotNull()
            assertThat(otelTesting.logRecords).isEmpty()
            instrumentation.install(context, fakeRum())
            queuedTask!!.run()
        }
        queuedReplay!!.run()
        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(SESSION_ID)),
        ).isEqualTo("crashed-session")
        assertThat(store.readContext()?.sessionId).isEqualTo("current-session")
        assertThat(previousStore.readCrashRecord()).isNull()
    }

    @Test
    fun `does not install the signal handler when current context cannot be persisted`() {
        val marker = File(tempDir, "native-crash-record.properties")
        val store = mockk<NativeCrashStore>(relaxed = true)
        every { store.crashRecordPath } returns marker
        every { store.readRecoveryState() } returns NativeCrashRead.Missing
        every { store.readCrashRecordForRecovery() } returns NativeCrashRead.Missing
        every { store.deleteCrashFiles() } returns true
        every { store.deleteRecoveryState() } returns true
        every { store.readContext() } returns null
        every { store.writeContext(any()) } returns false
        val packageManager = mockk<PackageManager>()
        val applicationContext = mockk<Context>()
        val context = mockk<Context>()
        every { context.applicationContext } returns applicationContext
        every { applicationContext.packageManager } returns packageManager
        every { applicationContext.packageName } returns "test.app"
        every { packageManager.getPackageInfo("test.app", 0) } throws
            PackageManager.NameNotFoundException()
        var signalHandlerInstalled = false
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = { storageFor(store) },
                capture = NativeCrashCapture(directExecutor),
                replayExecutor = directExecutor,
                signalHandlerInstaller = { _, _, _ ->
                    signalHandlerInstalled = true
                    true
                },
            )

        instrumentation.install(context, fakeRum())

        assertThat(signalHandlerInstalled).isFalse()
        verify {
            Log.w(
                any<String>(),
                "Could not persist the initial native crash context",
            )
        }
    }

    @Test
    fun `prepares the marker directory before native installation`() {
        val marker = File(tempDir, "missing/native-crash-record.properties")

        assertThat(prepareCrashRecordDirectory(marker)).isTrue()
        assertThat(marker.parentFile).isDirectory()
    }

    @Test
    fun `rejects an unusable marker directory`() {
        val fileInsteadOfDirectory = File(tempDir, "not-a-directory").apply { writeText("occupied") }
        val marker = File(fileInsteadOfDirectory, "native-crash-record.properties")

        assertThat(prepareCrashRecordDirectory(marker)).isFalse()
        assertThat(marker.parentFile).isFile()
    }

    @Test
    fun `loads the native library and installs the handler`() {
        val marker = File(tempDir, "missing/native-crash-record.properties")
        var loadedLibrary: String? = null
        var installedPath: String? = null
        var installedSnapshotPath: String? = null
        val snapshot = File(marker.parentFile, "native-crash-snapshot.bin")
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = { loadedLibrary = it },
                nativeInstall = { path, snapshotPath, property ->
                    assertThat(requireNotNull(property).toString(Charsets.US_ASCII)).isEqualTo("session.id=installed\n")
                    installedPath = path
                    installedSnapshotPath = snapshotPath
                    true
                },
                nativeUpdate = { _, verifyBindingOnly -> check(verifyBindingOnly) },
            )

        assertThat(installer.prepare(marker)).isTrue()
        assertThat(installer.install(marker, snapshot, "installed")).isTrue()
        assertThat(loadedLibrary).isEqualTo("otel_android_native_crash")
        assertThat(installedPath).isEqualTo(marker.absolutePath)
        assertThat(installedSnapshotPath).isEqualTo(snapshot.absolutePath)
    }

    @Test
    fun `does not load the native library when the marker directory is unusable`() {
        val fileInsteadOfDirectory = File(tempDir, "not-a-directory").apply { writeText("occupied") }
        val marker = File(fileInsteadOfDirectory, "native-crash-record.properties")
        var libraryLoaded = false
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = { libraryLoaded = true },
                nativeInstall = { _, _, _ -> true },
            )

        assertThat(installer.prepare(marker)).isFalse()
        assertThat(libraryLoaded).isFalse()
    }

    @Test
    fun `returns false when the native library cannot be loaded`() {
        val marker = File(tempDir, "native-crash-record.properties")
        val failure = UnsatisfiedLinkError("missing library")
        val installer =
            JniNativeSignalHandlerInstaller(
                loadLibrary = { throw failure },
                nativeInstall = { _, _, _ -> true },
            )

        assertThat(installer.prepare(marker)).isFalse()
        verify {
            Log.w(
                any<String>(),
                "Failed to load native crash signal handler",
                failure,
            )
        }
    }

    @Test
    fun `pending replay does not delay capture or session context updates`() {
        val storage = NativeCrashStorage(tempDir)
        val store = storage.currentStore
        var installedMarkerPath: File? = null
        var replay: Runnable? = null
        writeMarker(signalNumber = 11, timestampNanos = 1_783_598_400_000_000_000L)
        val packageInfo =
            PackageInfo().apply {
                versionName = "1.2.3"
            }
        val packageManager = mockk<PackageManager>()
        val applicationContext = mockk<Context>()
        val context = mockk<Context>()
        every { context.applicationContext } returns applicationContext
        every { applicationContext.packageManager } returns packageManager
        every { applicationContext.packageName } returns "test.app"
        every { packageManager.getPackageInfo("test.app", 0) } returns packageInfo
        val sessionProvider =
            RecordingSessionProvider(
                sessionId = "install-session",
                sessionStartedOnRegistration = "started-session",
            )
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = { actualContext ->
                    assertThat(actualContext).isSameAs(applicationContext)
                    storage
                },
                capture = NativeCrashCapture(directExecutor),
                replayExecutor = { replay = it },
                signalHandlerInstaller = { markerPath, snapshotPath, seed ->
                    assertThat(seed).isEqualTo("started-session")
                    installedMarkerPath = markerPath
                    assertThat(snapshotPath).isEqualTo(store.crashSnapshotPath)
                    true
                },
            )

        instrumentation.install(context, fakeRum(sessionProvider))

        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(installedMarkerPath).isEqualTo(store.crashRecordPath)
        sessionProvider.observer!!.onSessionStarted(session("updated-session"), session("started-session"))
        assertThat(store.readContext())
            .isEqualTo(
                NativeCrashContext(
                    sessionId = "updated-session",
                    serviceVersion = "1.2.3",
                    osName = "Android",
                    osVersion = Build.VERSION.RELEASE,
                ),
            )
        assertThat(sessionProvider.observer).isNotNull()
        assertThat(installedMarkerPath).isEqualTo(store.crashRecordPath)
        replay!!.run()
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(store.readContext()?.sessionId).isEqualTo("updated-session")
    }

    @Test
    fun `storage initialization failure does not crash the app`() {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val failure = java.io.IOException("unavailable directory")
        NativeCrashInstrumentation(
            storageFactory = { throw failure },
            capture = NativeCrashCapture(directExecutor),
            replayExecutor = { error("Replay must not run") },
            signalHandlerInstaller = { _, _, _ -> error("Capture must not run") },
        ).install(context, fakeRum())
        verify { Log.w(any<String>(), "Failed to prepare native crash storage", failure) }
    }

    @Test
    fun `continues installation when the native handler is unavailable`() {
        val store = FileNativeCrashStore(tempDir)
        val packageManager = mockk<PackageManager>()
        val applicationContext = mockk<Context>()
        val context = mockk<Context>()
        every { context.applicationContext } returns applicationContext
        every { applicationContext.packageManager } returns packageManager
        every { applicationContext.packageName } returns "test.app"
        every { packageManager.getPackageInfo("test.app", 0) } throws
            PackageManager.NameNotFoundException()
        val sessionProvider = RecordingSessionProvider(sessionId = "install-session")
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = { storageFor(store) },
                capture = NativeCrashCapture(directExecutor),
                replayExecutor = directExecutor,
                signalHandlerInstaller = { _, _, _ -> false },
            )

        instrumentation.install(context, fakeRum(sessionProvider))

        assertThat(store.readContext()?.sessionId).isEqualTo("install-session")
        assertThat(sessionProvider.observer).isNotNull()
        verify {
            Log.w(
                any<String>(),
                "Failed to install native crash signal handler",
            )
        }
    }

    @Test
    fun `replays the session in the signal marker even if the context write was still pending`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(6, 1_783_598_400_000_000_000L)
        markerFile().appendText("session.id=replacement\n")
        writeContext(crashContext("expired"))

        reporter(store).replayPreviousCrash()

        val attributes = otelTesting.logRecords.single().attributes
        assertThat(attributes.get(stringKey(SESSION_ID))).isEqualTo("replacement")
        assertThat(attributes.get(stringKey(SERVICE_VERSION))).isEqualTo("expired-version")
    }

    @Test
    fun `unknown marker session does not inherit stale context`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(6, 1_783_598_400_000_000_000L)
        markerFile().appendBytes(sessionMarkerProperty(null))
        writeContext(crashContext("expired"))
        reporter(store).replayPreviousCrash()
        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(SESSION_ID)),
        ).isEqualTo("")
    }

    @Test
    fun `replays a valid marker with crash-time context`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(
            signalNumber = 11,
            timestampNanos = 1_783_598_400_000_000_000L,
        )
        writeContext(crashContext("crashed"))

        reporter(store).replayPreviousCrash()
        store.writeContext(crashContext("current"))

        assertThat(otelTesting.logRecords).hasSize(1)
        val log = otelTesting.logRecords.single()
        assertThat(log.eventName).isEqualTo("app.crash")
        assertThat(log.timestampEpochNanos).isEqualTo(1_783_598_400_000_000_000L)
        assertThat(log.attributes.get(stringKey(EXCEPTION_TYPE))).isEqualTo("SIGSEGV")
        assertThat(log.attributes.get(stringKey(EXCEPTION_MESSAGE)))
            .isEqualTo("Native crash signal SIGSEGV (11)")
        assertThat(log.attributes.get(stringKey(SESSION_ID))).isEqualTo("crashed-session")
        assertThat(log.attributes.get(stringKey(SERVICE_VERSION))).isEqualTo("crashed-version")
        assertThat(log.attributes.get(stringKey(OS_NAME))).isEqualTo("crashed-os")
        assertThat(log.attributes.get(stringKey(OS_VERSION))).isEqualTo("crashed-os-version")
        assertThat(store.readCrashRecord()).isNull()
        assertThat(store.readContext()).isEqualTo(crashContext("current"))
    }

    @Test
    fun `attaches recovered native frames from a matching snapshot`() {
        val record = NativeCrashRecord(11, Instant.ofEpochSecond(1_783_598_400))
        val store = mockk<NativeCrashStore>(relaxed = true)
        every { store.readContext() } returns crashContext("crashed")
        every { store.readRecoveryState() } returns NativeCrashRead.Missing
        every { store.readCrashRecordForRecovery() } returns NativeCrashRead.Success(record)
        every { store.readCrashSnapshotForRecovery(record) } returns NativeCrashRead.Success(snapshot())
        every { store.writeRecoveryState(any()) } returns true
        every { store.deleteCrashFiles() } returns true
        every { store.deleteRecoveryState() } returns true

        reporter(store).replayPreviousCrash()

        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(EXCEPTION_STACKTRACE)),
        ).isEqualTo("#00 pc 0000000000000120  libapp.so (BuildId: 1234abcd)")
        verify(exactly = 1) { store.deleteCrashFiles() }
    }

    @Test
    fun `replays marker only and removes a malformed snapshot`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(signalNumber = 11, timestampNanos = 1_783_598_400_000_000_000L)
        store.crashSnapshotPath.writeText("not a snapshot")

        reporter(store).replayPreviousCrash()

        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(EXCEPTION_STACKTRACE)),
        ).isNull()
        assertThat(store.crashSnapshotPath).doesNotExist()
    }

    @Test
    fun `removes an orphan snapshot without emitting`() {
        val store = FileNativeCrashStore(tempDir)
        store.crashSnapshotPath.writeText("orphan")

        reporter(store).replayPreviousCrash()

        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(store.crashSnapshotPath).doesNotExist()
    }

    @Test
    fun `reads the native marker format with nanosecond precision`() {
        val store = FileNativeCrashStore(tempDir)
        markerFile().apply {
            parentFile?.mkdirs()
            writeText(
                "signal.number=11\n" +
                    "timestamp.epoch_nanos=1783598400123456789\n",
            )
        }

        assertThat(store.readCrashRecord())
            .isEqualTo(
                NativeCrashRecord(
                    signalNumber = 11,
                    timestamp = Instant.ofEpochSecond(1_783_598_400, 123_456_789),
                ),
            )
    }

    @Test
    fun `replays a valid marker without crash-time context`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(signalNumber = 11, timestampNanos = 1_783_598_400_000_000_000L)

        reporter(store).replayPreviousCrash()

        val attributes = otelTesting.logRecords.single().attributes
        assertThat(attributes.get(stringKey(SESSION_ID))).isNull()
        assertThat(attributes.get(stringKey(SERVICE_VERSION))).isNull()
        assertThat(attributes.get(stringKey(OS_NAME))).isNull()
        assertThat(attributes.get(stringKey(OS_VERSION))).isNull()
    }

    @Test
    fun `replays a valid marker when crash-time context is corrupt`() {
        val store = FileNativeCrashStore(tempDir)
        contextFile().apply {
            parentFile?.mkdirs()
            writeText("session.id=\\uZZZZ\n")
        }
        writeMarker(signalNumber = 11, timestampNanos = 1_783_598_400_000_000_000L)

        reporter(store).replayPreviousCrash()
        store.writeContext(crashContext("current"))

        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(SESSION_ID)),
        ).isNull()
        assertThat(store.readContext()).isEqualTo(crashContext("current"))
    }

    @Test
    fun `maps native signal numbers to names`() {
        val signalNumbers = listOf(4, 5, 6, 7, 8, 11, 31, 15)

        val signalNames = signalNumbers.map { NativeCrashRecord(it, Instant.EPOCH).signalName }

        assertThat(signalNames)
            .containsExactly(
                "SIGILL",
                "SIGTRAP",
                "SIGABRT",
                "SIGBUS",
                "SIGFPE",
                "SIGSEGV",
                "SIGSYS",
                "SIG15",
            )
    }

    @Test
    fun `does not emit when the marker is missing`() {
        val store = FileNativeCrashStore(tempDir)

        reporter(store).replayPreviousCrash()
        store.writeContext(crashContext("current"))

        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(store.readContext()).isEqualTo(crashContext("current"))
    }

    @Test
    fun `ignores and removes a malformed marker`() {
        val store = FileNativeCrashStore(tempDir)
        markerFile().apply {
            parentFile?.mkdirs()
            writeText("signal.number=not-a-number\ntimestamp.epoch_nanos=123\n")
        }

        reporter(store).replayPreviousCrash()
        store.writeContext(crashContext("current"))

        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(markerFile()).doesNotExist()
    }

    @Test
    fun `ignores and removes markers with invalid timestamps`() {
        val store = FileNativeCrashStore(tempDir)
        val invalidTimestamps = listOf(null, "not-a-number", "0", "-1")

        invalidTimestamps.forEach { timestamp ->
            markerFile().apply {
                parentFile?.mkdirs()
                writeText(
                    buildString {
                        appendLine("signal.number=11")
                        timestamp?.let { appendLine("timestamp.epoch_nanos=$it") }
                    },
                )
            }

            assertThat(store.readCrashRecord()).isNull()
            assertThat(markerFile()).doesNotExist()
        }
    }

    @Test
    fun `does not replay an already consumed marker`() {
        val store = FileNativeCrashStore(tempDir)
        writeMarker(
            signalNumber = 6,
            timestampNanos = 1_783_598_400_000_000_000L,
        )
        writeContext(crashContext("crashed"))
        val reporter = reporter(store)

        reporter.replayPreviousCrash()
        store.writeContext(crashContext("current"))
        reporter.replayPreviousCrash()
        store.writeContext(crashContext("later"))

        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(store.readContext()).isEqualTo(crashContext("later"))
    }

    @Test
    fun `updates persisted context when the session changes`() {
        val store = FileNativeCrashStore(tempDir)
        val observer = NativeCrashSessionObserver(store, crashContext("original"), directExecutor)

        observer.onSessionStarted(session("new-session"), session("old-session"))

        assertThat(store.readContext()).isEqualTo(crashContext("original").copy(sessionId = "new-session"))
    }

    @Test
    fun `publishes rotations before the queued context write and only for an installed handler`() {
        val store = FileNativeCrashStore(tempDir)
        val tasks = ArrayDeque<Runnable>()
        val observer = NativeCrashSessionObserver(store, crashContext("original"), tasks::addLast)
        val failed = mockk<NativeSignalHandlerInstaller>()
        every { failed.prepare(any()) } returns true
        every { failed.install(any(), any(), any()) } returns false
        assertThat(observer.installHandler(failed)).isFalse()
        observer.onSessionStarted(session("new"), session("initial"))
        verify(exactly = 0) { failed.updateSession(any()) }
        val installed = mockk<NativeSignalHandlerInstaller>()
        every { installed.prepare(any()) } returns true
        every { installed.install(any(), any(), "new") } returns true
        justRun { installed.updateSession(any()) }
        assertThat(observer.installHandler(installed)).isTrue()
        observer.onSessionStarted(session("next"), session("new"))
        verify(exactly = 1) { installed.updateSession("next") }
        assertThat(store.readContext()).isNull()
        tasks.forEach(Runnable::run)
        assertThat(store.readContext()?.sessionId).isEqualTo("next")
    }

    @Test
    fun `replaces an existing persisted context`() {
        val store = FileNativeCrashStore(tempDir)

        assertThat(store.writeContext(crashContext("first"))).isTrue()
        assertThat(store.writeContext(crashContext("second"))).isTrue()

        assertThat(store.readContext()).isEqualTo(crashContext("second"))
    }

    private fun storageFor(store: NativeCrashStore): NativeCrashStorage =
        mockk<NativeCrashStorage>(relaxed = true).also { every { it.currentStore } returns store }

    private fun reporter(store: NativeCrashStore): NativeCrashReporter = NativeCrashReporter(store, fakeRum())

    private fun writeMarker(
        signalNumber: Int,
        timestampNanos: Long,
    ) {
        val path =
            markerFile().apply {
                parentFile?.mkdirs()
            }
        val properties =
            Properties().apply {
                setProperty("signal.number", signalNumber.toString())
                setProperty("timestamp.epoch_nanos", timestampNanos.toString())
            }
        FileOutputStream(path).use { properties.store(it, null) }
    }

    private fun writeContext(context: NativeCrashContext) {
        FileNativeCrashStore(tempDir).writeContext(context)
    }

    private fun markerFile(): File = File(tempDir, "native-crash-record.properties")

    private fun contextFile(): File = File(tempDir, "native-crash-context.properties")

    private fun session(sessionId: String): Session =
        object : Session {
            override val id: String = sessionId
            override val startTimestamp: Long = 0
        }

    private fun crashContext(prefix: String): NativeCrashContext =
        NativeCrashContext(
            sessionId = "$prefix-session",
            serviceVersion = "$prefix-version",
            osName = "$prefix-os",
            osVersion = "$prefix-os-version",
        )

    private fun snapshot(): NativeCrashSnapshot =
        NativeCrashSnapshot(
            architecture = NativeCrashArchitecture.ARM64,
            programCounter = 0x1120UL,
            stackPointer = 0x8000UL,
            framePointer = 0UL,
            linkRegister = 0UL,
            modules =
                listOf(
                    NativeCrashModule(
                        loadBias = 0x1000UL,
                        executableStart = 0x1100UL,
                        executableEnd = 0x2000UL,
                        name = "libapp.so",
                        buildId = "1234abcd",
                    ),
                ),
            stackStart = 0x8000UL,
            stack = byteArrayOf(),
        )

    private fun fakeRum(sessionProvider: SessionProvider = SessionProvider { "current-session" }): OpenTelemetryRum =
        object : OpenTelemetryRum {
            override val openTelemetry: OpenTelemetry = otelTesting.openTelemetry
            override val sessionProvider: SessionProvider = sessionProvider
            override val clock: Clock = Clock.getDefault()

            override fun emitEvent(
                eventName: String,
                body: String,
                attributes: Attributes,
            ) {}

            override fun shutdown() {}
        }

    private class RecordingSessionProvider(
        private var sessionId: String,
        private val sessionStartedOnRegistration: String? = null,
    ) : SessionProvider,
        SessionPublisher {
        var observer: SessionObserver? = null

        override fun getSessionId(): String = sessionId

        override fun addObserver(observer: SessionObserver) {
            this.observer = observer
            sessionStartedOnRegistration?.let { newSessionId ->
                val previousId = sessionId
                sessionId = newSessionId
                observer.onSessionStarted(
                    object : Session {
                        override val id: String = newSessionId
                        override val startTimestamp: Long = 0
                    },
                    object : Session {
                        override val id: String = previousId
                        override val startTimestamp: Long = 0
                    },
                )
            }
        }
    }

    private companion object {
        val directExecutor = java.util.concurrent.Executor { command -> command.run() }

        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }
}

class NativeCrashRecoveryTest {
    @TempDir
    lateinit var tempDir: File

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
    }

    @AfterEach
    fun cleanup() {
        otelTesting.clearLogRecords()
        unmockkStatic(Log::class)
    }

    @Test
    fun `bounds snapshot retries by attempts and age`() {
        val attemptStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        attemptStore.snapshot = NativeCrashRead.Failed
        val attemptReporter = reporter(attemptStore)
        assertThat(attemptReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(attemptReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(attemptReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(
            otelTesting.logRecords
                .single()
                .attributes
                .get(stringKey(EXCEPTION_STACKTRACE)),
        ).isNull()
        otelTesting.clearLogRecords()
        val ageStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        ageStore.snapshot = NativeCrashRead.Failed
        ageStore.recoveryState = recoveryState(NativeCrashRecoveryPhase.SNAPSHOT_READ)
        val result = reporter(ageStore, nowMillis = { 86_402_000 }).replayPreviousCrash()
        assertThat(result).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `bounds marker retries without emitting`() {
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        val reporter = reporter(store)
        assertThat(reporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(reporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(reporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(store.recoveryState).isEqualTo(NativeCrashRead.Missing)
    }

    @Test
    fun `cleanup has its own attempt budget after marker reads fail`() {
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        repeat(2) {
            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        }
        store.marker = NativeCrashRead.Missing
        store.crashFilesDeleteSucceeds = false

        for (attempt in 1..2) {
            assertThat(reporter(store, nowMillis = { 3_000 }).replayPreviousCrash())
                .isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
            val state = (store.recoveryState as NativeCrashRead.Success).value
            assertThat(state.phase).isEqualTo(NativeCrashRecoveryPhase.CLEANUP)
            assertThat(state.attempts).isEqualTo(attempt)
            assertThat(state.firstAttemptEpochMillis).isEqualTo(2_000)
        }
        repeat(2) {
            assertThat(reporter(store, nowMillis = { 3_000 }).replayPreviousCrash())
                .isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            assertThat((store.recoveryState as NativeCrashRead.Success).value.phase)
                .isEqualTo(NativeCrashRecoveryPhase.ABANDONED)
        }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `snapshot retries start a new attempt budget but keep the marker read deadline`() {
        val firstAttempt = record.timestamp.toEpochMilli() + 1_000
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        store.snapshot = NativeCrashRead.Failed
        store.recoveryState =
            recoveryState(NativeCrashRecoveryPhase.MARKER_READ, 2, firstAttempt, crashRecord = null)

        assertThat(reporter(store, nowMillis = { firstAttempt + 86_399_999 }).replayPreviousCrash())
            .isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        val state = (store.recoveryState as NativeCrashRead.Success).value
        assertThat(state.phase).isEqualTo(NativeCrashRecoveryPhase.SNAPSHOT_READ)
        assertThat(state.attempts).isEqualTo(1)
        assertThat(state.firstAttemptEpochMillis).isEqualTo(firstAttempt)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(reporter(store, nowMillis = { firstAttempt + 86_400_000 }).replayPreviousCrash())
            .isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `failed retry persistence does not emit an unclaimed crash`() {
        for (marker in listOf(NativeCrashRead.Failed, NativeCrashRead.Success(record))) {
            val store = FakeNativeCrashStore(tempDir, marker)
            store.snapshot = NativeCrashRead.Failed
            store.stateWriteSucceeds = false
            store.crashFilesDeleteSucceeds = false

            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            assertThat(store.marker).isEqualTo(marker)
            assertThat(store.recoveryState).isEqualTo(NativeCrashRead.Missing)
            assertThat(otelTesting.logRecords).isEmpty()
        }
    }

    @Test
    fun `a different crash does not inherit either read budget`() {
        val previous = record.copy(timestamp = record.timestamp.minusSeconds(1))
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        store.recoveryState =
            recoveryState(NativeCrashRecoveryPhase.SNAPSHOT_READ, 2, crashRecord = previous)
                .let { NativeCrashRead.Success(it.value.copy(markerReadAttempts = 1)) }
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        store.marker = NativeCrashRead.Success(record)
        store.snapshot = NativeCrashRead.Failed
        val now = record.timestamp.toEpochMilli() + 1_000

        assertThat(reporter(store, nowMillis = { now }).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        val state = (store.recoveryState as NativeCrashRead.Success).value
        assertThat(state.matches(record)).isTrue()
        assertThat(state.attempts).isEqualTo(1)
        assertThat(state.markerReadAttempts).isZero()
        assertThat(state.firstAttemptEpochMillis).isEqualTo(now)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `large marker failure counts after snapshot reads cannot wrap into another retry`() {
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        store.recoveryState =
            recoveryState(NativeCrashRecoveryPhase.SNAPSHOT_READ)
                .let { NativeCrashRead.Success(it.value.copy(markerReadAttempts = Int.MAX_VALUE)) }

        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(store.recoveryState).isEqualTo(NativeCrashRead.Missing)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `does not replay a durable claim after process death`() {
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        val processDeath = SimulatedProcessDeath()
        assertThatThrownBy {
            reporter(store, fakeRum(otel = { throw processDeath })).replayPreviousCrash()
        }.isSameAs(processDeath)
        assertThat((store.recoveryState as NativeCrashRead.Success).value.phase)
            .isEqualTo(NativeCrashRecoveryPhase.DELIVERY_CLAIMED)
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `handles transient and exhausted cleanup without duplicate replay`() {
        val transientStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        transientStore.crashFilesDeleteSucceeds = false
        val transientReporter = reporter(transientStore)
        assertThat(transientReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(otelTesting.logRecords).hasSize(1)
        transientStore.crashFilesDeleteSucceeds = true
        assertThat(transientReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(transientStore.recoveryState).isEqualTo(NativeCrashRead.Missing)
        otelTesting.clearLogRecords()
        val exhaustedStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        exhaustedStore.crashFilesDeleteSucceeds = false
        val exhaustedReporter = reporter(exhaustedStore)
        assertThat(exhaustedReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(exhaustedReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(exhaustedReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat((exhaustedStore.recoveryState as NativeCrashRead.Success).value.phase)
            .isEqualTo(NativeCrashRecoveryPhase.ABANDONED)
        exhaustedStore.crashFilesDeleteSucceeds = true
        assertThat(exhaustedReporter.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(exhaustedStore.marker).isEqualTo(NativeCrashRead.Missing)
        assertThat(exhaustedStore.recoveryState).isEqualTo(NativeCrashRead.Missing)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `fails safely before and after the delivery claim`() {
        val unclaimedStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        unclaimedStore.stateWriteSucceeds = false
        unclaimedStore.crashFilesDeleteSucceeds = false
        assertThat(reporter(unclaimedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(unclaimedStore.marker).isEqualTo(NativeCrashRead.Success(record))
        unclaimedStore.crashFilesDeleteSucceeds = true
        assertThat(reporter(unclaimedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(unclaimedStore.marker).isEqualTo(NativeCrashRead.Missing)
        val claimedStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        val result =
            reporter(claimedStore, fakeRum(otel = { error("broken logger") }))
                .replayPreviousCrash()
        assertThat(result).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(claimedStore.marker).isEqualTo(NativeCrashRead.Missing)
    }

    @Test
    fun `handles malformed and failed recovery state safely`() {
        val malformedStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        malformedStore.recoveryState = NativeCrashRead.Malformed
        assertThat(reporter(malformedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(malformedStore.marker).isEqualTo(NativeCrashRead.Missing)
        val failedStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        failedStore.recoveryState = NativeCrashRead.Failed
        assertThat(reporter(failedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(failedStore.marker).isEqualTo(NativeCrashRead.Success(record))
        assertThat(otelTesting.logRecords).isEmpty()
        failedStore.recoveryState = NativeCrashRead.Missing
        assertThat(reporter(failedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
        val noCrashStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Missing)
        noCrashStore.recoveryState = NativeCrashRead.Failed
        assertThat(reporter(noCrashStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(noCrashStore.recoveryState).isEqualTo(NativeCrashRead.Missing)
    }

    @Test
    fun `keeps the original retry deadline across phases`() {
        val firstAttempt = record.timestamp.toEpochMilli() + 1_000
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        store.recoveryState =
            recoveryState(
                phase = NativeCrashRecoveryPhase.MARKER_READ,
                attempts = 2,
                firstAttemptEpochMillis = firstAttempt,
                crashRecord = null,
            )
        store.crashFilesDeleteSucceeds = false
        val result = reporter(store, nowMillis = { firstAttempt + 86_400_000 }).replayPreviousCrash()
        assertThat(result).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat((store.recoveryState as NativeCrashRead.Success).value)
            .extracting({ it.phase }, { it.firstAttemptEpochMillis })
            .containsExactly(NativeCrashRecoveryPhase.ABANDONED, firstAttempt)

        val reverseStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        reverseStore.recoveryState =
            recoveryState(
                phase = NativeCrashRecoveryPhase.SNAPSHOT_READ,
                attempts = 2,
                firstAttemptEpochMillis = firstAttempt,
            )
        reverseStore.crashFilesDeleteSucceeds = false
        assertThat(reporter(reverseStore, nowMillis = { firstAttempt + 86_400_000 }).replayPreviousCrash())
            .isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat((reverseStore.recoveryState as NativeCrashRead.Success).value)
            .extracting({ it.phase }, { it.firstAttemptEpochMillis })
            .containsExactly(NativeCrashRecoveryPhase.ABANDONED, firstAttempt)
    }

    @Test
    fun `retries when crash files are removed but recovery state remains`() {
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        store.recoveryStateDeleteSucceeds = false
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        assertThat(store.marker).isEqualTo(NativeCrashRead.Missing)
        assertThat(otelTesting.logRecords).hasSize(1)
        store.recoveryStateDeleteSucceeds = true
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(store.recoveryState).isEqualTo(NativeCrashRead.Missing)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `does not let abandoned state suppress a newer crash`() {
        val firstAttempt = record.timestamp.plusSeconds(2).toEpochMilli()
        val newerRecord = record.copy(timestamp = record.timestamp.plusSeconds(1))
        val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
        store.recoveryState =
            recoveryState(
                phase = NativeCrashRecoveryPhase.ABANDONED,
                attempts = 3,
                firstAttemptEpochMillis = firstAttempt,
                crashRecord = null,
            )
        store.crashFilesDeleteSucceeds = false
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        val anchoredState = (store.recoveryState as NativeCrashRead.Success).value
        assertThat(anchoredState.matches(record)).isTrue()
        assertThat(anchoredState.firstAttemptEpochMillis).isEqualTo(firstAttempt)
        store.crashFilesDeleteSucceeds = true
        store.marker = NativeCrashRead.Failed
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(store.marker).isEqualTo(NativeCrashRead.Failed)
        assertThat(store.recoveryState).isEqualTo(NativeCrashRead.Success(anchoredState))
        store.marker = NativeCrashRead.Success(newerRecord)
        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords.single().timestampEpochNanos)
            .isEqualTo(1_783_598_401_000_000_000L)
    }

    @Test
    fun `pending recovery never disables current launch capture`() {
        val previous = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
        val current = FakeNativeCrashStore(File(tempDir, "current"), NativeCrashRead.Missing)
        val storage = mockk<NativeCrashStorage>()
        every { storage.currentStore } returns current
        every { storage.replayPreviousCrashes(any()) } answers {
            firstArg<(NativeCrashStore) -> Unit>().invoke(previous)
        }
        var handlerInstalled = false
        val instrumentation =
            NativeCrashInstrumentation(
                storageFactory = { storage },
                capture = NativeCrashCapture(directExecutor),
                replayExecutor = directExecutor,
                signalHandlerInstaller = { markerPath, snapshotPath, _ ->
                    assertThat(markerPath).isEqualTo(current.crashRecordPath)
                    assertThat(snapshotPath).isEqualTo(current.crashSnapshotPath)
                    assertThat(previous.recoveryState).isEqualTo(NativeCrashRead.Missing)
                    handlerInstalled = true
                    true
                },
            )
        instrumentation.install(contextForInstallation(), fakeRum())
        assertThat(handlerInstalled).isTrue()
        assertThat(current.contextWriteCount).isEqualTo(1)
        assertThat(previous.contextWriteCount).isZero()
        assertThat((previous.recoveryState as NativeCrashRead.Success).value.phase).isEqualTo(NativeCrashRecoveryPhase.MARKER_READ)
    }

    @Test
    fun `identity-free cleanup does not discard a newer crash in the same millisecond`() {
        for (phase in listOf(NativeCrashRecoveryPhase.CLEANUP, NativeCrashRecoveryPhase.ABANDONED)) {
            otelTesting.clearLogRecords()
            val newerRecord = record.copy(timestamp = record.timestamp.plusNanos(1))
            val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(newerRecord))
            store.recoveryState =
                recoveryState(phase, firstAttemptEpochMillis = record.timestamp.toEpochMilli(), crashRecord = null)

            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            assertThat(otelTesting.logRecords.single().timestampEpochNanos).isEqualTo(1_783_598_400_000_000_001L)
            assertThat(store.marker).isEqualTo(NativeCrashRead.Missing)
            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            assertThat(otelTesting.logRecords).hasSize(1)
        }
    }

    @Test
    fun `unreadable delivery state is never overwritten to force progress`() {
        val store = mockk<NativeCrashStore>()
        every { store.readRecoveryState() } returns NativeCrashRead.Failed
        every { store.readCrashRecordForRecovery() } returns NativeCrashRead.Success(record)
        val recovery = reporter(store, nowMillis = { Long.MAX_VALUE })

        repeat(4) {
            assertThat(recovery.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
        }
        verify(exactly = 4) { store.readRecoveryState() }
        verify(exactly = 4) { store.readCrashRecordForRecovery() }
        confirmVerified(store)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `non-positive clocks do not escape recovery or its error handler`() {
        for (now in listOf(0L, -1L, Long.MIN_VALUE)) {
            val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Missing)
            assertThat(reporter(store, nowMillis = { now }).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            val failedStore =
                object : NativeCrashStore by store {
                    override fun readRecoveryState(): NativeCrashRead<NativeCrashRecoveryState> = error("state read failed")
                }
            assertThat(reporter(failedStore, nowMillis = { now }).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)

            val retryStore = FakeNativeCrashStore(tempDir, NativeCrashRead.Failed)
            val recovery = reporter(retryStore, nowMillis = { now })
            repeat(2) { assertThat(recovery.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING) }
            val state = (retryStore.recoveryState as NativeCrashRead.Success).value
            assertThat(state.firstAttemptEpochMillis).isEqualTo(1)
            assertThat(state.isValid()).isTrue()
            assertThat(recovery.replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `large stored attempt counts cannot wrap into another retry`() {
        for (phase in listOf(NativeCrashRecoveryPhase.SNAPSHOT_READ, NativeCrashRecoveryPhase.CLEANUP)) {
            otelTesting.clearLogRecords()
            val store = FakeNativeCrashStore(tempDir, NativeCrashRead.Success(record))
            store.snapshot = NativeCrashRead.Failed
            store.crashFilesDeleteSucceeds = false
            store.recoveryState = recoveryState(phase, attempts = Int.MAX_VALUE)

            val snapshotPhase = phase == NativeCrashRecoveryPhase.SNAPSHOT_READ
            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(
                if (snapshotPhase) NativeCrashRecoveryResult.RETRY_PENDING else NativeCrashRecoveryResult.COMPLETE,
            )
            val state = (store.recoveryState as NativeCrashRead.Success).value
            assertThat(state.phase).isEqualTo(
                if (snapshotPhase) NativeCrashRecoveryPhase.CLEANUP else NativeCrashRecoveryPhase.ABANDONED,
            )
            assertThat(state.attempts).isBetween(0, 3)
            assertThat(state.isValid()).isTrue()
            assertThat(otelTesting.logRecords).hasSize(if (snapshotPhase) 1 else 0)
        }
    }

    private fun reporter(
        store: NativeCrashStore,
        openTelemetryRum: OpenTelemetryRum = fakeRum(),
        nowMillis: () -> Long = { 2_000 },
    ): NativeCrashReporter = NativeCrashReporter(store, openTelemetryRum, nowMillis)

    private fun contextForInstallation(): Context {
        val applicationContext = mockk<Context>(relaxed = true)
        val context = mockk<Context>()
        every { context.applicationContext } returns applicationContext
        every { applicationContext.packageName } returns "test.app"
        return context
    }

    private fun recoveryState(
        phase: NativeCrashRecoveryPhase,
        attempts: Int = 0,
        firstAttemptEpochMillis: Long = 2_000,
        crashRecord: NativeCrashRecord? = record,
    ): NativeCrashRead.Success<NativeCrashRecoveryState> =
        NativeCrashRead.Success(
            NativeCrashRecoveryState.create(phase, firstAttemptEpochMillis, crashRecord).copy(attempts = attempts),
        )

    private fun fakeRum(otel: () -> OpenTelemetry = { otelTesting.openTelemetry }): OpenTelemetryRum =
        mockk(relaxed = true) {
            every { openTelemetry } answers { otel() }
            every { sessionProvider } returns SessionProvider { "current-session" }
        }

    private class FakeNativeCrashStore(
        directory: File,
        var marker: NativeCrashRead<NativeCrashRecord>,
    ) : NativeCrashStore {
        override val crashRecordPath = File(directory, "marker")
        override val crashSnapshotPath = File(directory, "snapshot")
        var snapshot: NativeCrashRead<NativeCrashSnapshot> = NativeCrashRead.Missing
        var recoveryState: NativeCrashRead<NativeCrashRecoveryState> = NativeCrashRead.Missing
        var stateWriteSucceeds = true
        var crashFilesDeleteSucceeds = true
        var recoveryStateDeleteSucceeds = true
        var contextWriteCount = 0

        override fun readCrashRecord(): NativeCrashRecord? = (marker as? NativeCrashRead.Success)?.value

        override fun readCrashRecordForRecovery(): NativeCrashRead<NativeCrashRecord> = marker

        override fun readCrashSnapshot(record: NativeCrashRecord): NativeCrashSnapshot? = (snapshot as? NativeCrashRead.Success)?.value

        override fun readCrashSnapshotForRecovery(record: NativeCrashRecord): NativeCrashRead<NativeCrashSnapshot> = snapshot

        override fun readRecoveryState(): NativeCrashRead<NativeCrashRecoveryState> = recoveryState

        override fun writeRecoveryState(state: NativeCrashRecoveryState): Boolean =
            stateWriteSucceeds.also { if (it) recoveryState = NativeCrashRead.Success(state) }

        override fun deleteCrashSnapshot(): Boolean = crashFilesDeleteSucceeds

        override fun deleteCrashFiles(): Boolean {
            if (crashFilesDeleteSucceeds) {
                marker = NativeCrashRead.Missing
                snapshot = NativeCrashRead.Missing
            }
            return crashFilesDeleteSucceeds
        }

        override fun deleteRecoveryState(): Boolean {
            if (recoveryStateDeleteSucceeds) recoveryState = NativeCrashRead.Missing
            return recoveryStateDeleteSucceeds
        }

        override fun readContext(): NativeCrashContext? = null

        override fun writeContext(context: NativeCrashContext): Boolean = true.also { contextWriteCount++ }
    }

    private class SimulatedProcessDeath : VirtualMachineError()

    private companion object {
        val record = NativeCrashRecord(11, Instant.ofEpochSecond(1_783_598_400))
        val directExecutor = java.util.concurrent.Executor { command -> command.run() }

        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }
}
