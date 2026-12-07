/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.nativecrash

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.time.Instant

class NativeCrashReplayFailureTest {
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
    fun `consecutive crashes retain their own context and skip a legacy delivery claim`() {
        val legacy = fileStoreWithCrashFiles()
        assertThat(legacy.writeRecoveryState(NativeCrashRecoveryState.create(NativeCrashRecoveryPhase.DELIVERY_CLAIMED, 1, crashRecord)))
            .isTrue()
        val first = launch(1)
        val second = launch(2)
        val current = launch(3)
        listOf(first, second, current).forEachIndexed { index, storage ->
            val store = storage.currentStore
            assertThat(store.writeContext(NativeCrashContext("session-$index", "1", "Android", "29"))).isTrue()
            store.crashRecordPath.writeText("signal.number=11\ntimestamp.epoch_nanos=1783598400000000000\n")
        }

        current.replayPreviousCrashes { reporter(it).replayPreviousCrash() }

        assertThat(otelTesting.logRecords.map { it.attributes.get(stringKey(SESSION_ID)) })
            .containsExactly("session-1", "session-0")
        assertCrashFilesRemoved(legacy)
        assertThat(legacy.readRecoveryState()).isEqualTo(NativeCrashRead.Missing)
        assertThat(first.currentStore.crashRecordPath.parentFile).doesNotExist()
        assertThat(second.currentStore.crashRecordPath.parentFile).doesNotExist()
        assertThat(current.currentStore.readContext()?.sessionId).isEqualTo("session-2")
        assertThat(current.currentStore.readCrashRecord()).isEqualTo(crashRecord)
        val replayed = mutableListOf<File>()
        current.replayPreviousCrashes { replayed.add(it.crashRecordPath) }
        assertThat(replayed).isEmpty()

        launch(4).replayPreviousCrashes { reporter(it).replayPreviousCrash() }
        assertThat(otelTesting.logRecords.map { it.attributes.get(stringKey(SESSION_ID)) })
            .containsExactly("session-1", "session-0", "session-2")
    }

    @Test
    fun `unreadable old state leaves new capture and other reports independent`() {
        val previous = launch(1).currentStore
        assertThat(previous.writeContext(NativeCrashContext("old", "1", "Android", "29"))).isTrue()
        previous.crashRecordPath.writeText("signal.number=11\ntimestamp.epoch_nanos=1783598400000000000\n")
        assertThat(previous.writeRecoveryState(NativeCrashRecoveryState.create(NativeCrashRecoveryPhase.DELIVERY_CLAIMED, 1, crashRecord)))
            .isTrue()
        val state = File(previous.crashRecordPath.parentFile, "native-crash-recovery.properties")
        val stateBytes = state.readBytes()
        val current = launch(2)
        assertThat(current.currentStore.writeContext(NativeCrashContext("current", "1", "Android", "29"))).isTrue()
        current.currentStore.crashRecordPath.writeText("signal.number=11\ntimestamp.epoch_nanos=1783598400000000000\n")

        withUnreadableFile(state) {
            current.replayPreviousCrashes {
                assertThat(reporter(it).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
            }
            assertThat(otelTesting.logRecords).isEmpty()
            launch(3).replayPreviousCrashes { reporter(it).replayPreviousCrash() }
            assertThat(
                otelTesting.logRecords
                    .single()
                    .attributes
                    .get(stringKey(SESSION_ID)),
            ).isEqualTo("current")
            assertThat(previous.crashRecordPath).exists()
        }
        assertThat(state.readBytes()).isEqualTo(stateBytes)
        launch(4).replayPreviousCrashes { reporter(it).replayPreviousCrash() }
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(previous.crashRecordPath.parentFile).doesNotExist()
    }

    private fun launch(number: Int): NativeCrashStorage =
        NativeCrashStorage(tempDir, "launch-${number.toString().padStart(19, '0')}-00000000-0000-0000-0000-000000000001")

    @Test
    fun `failed directory sync does not emit and a retained claim stays suppressed after restart`() {
        val fileStore = fileStoreWithCrashFiles()
        val store =
            object : NativeCrashStore by fileStore {
                override fun deleteCrashFiles(): Boolean = false
            }
        every { Os.fsync(any()) } throws ErrnoException("fsync", OsConstants.EIO)

        assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(fileStore.crashRecordPath).exists()
        val state = (fileStore.readRecoveryState() as NativeCrashRead.Success).value
        assertThat(state.phase).isEqualTo(NativeCrashRecoveryPhase.ABANDONED)
        assertThat(state.matches(crashRecord)).isTrue()

        justRun { Os.fsync(any()) }
        val restartedStore = FileNativeCrashStore(tempDir)
        assertThat(reporter(restartedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
        assertCrashFilesRemoved(restartedStore)
        assertThat(restartedStore.readRecoveryState()).isEqualTo(NativeCrashRead.Missing)
        assertThat(reporter(restartedStore).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun `replays marker without a stacktrace when no frame can be recovered`() {
        val store = mockStore(snapshot(programCounter = 0x3000UL))

        reporter(store).replayPreviousCrash()

        assertReplayedWithoutStacktrace()
        verify(exactly = 1) { store.deleteCrashFiles() }
    }

    @Test
    fun `formats a 32-bit frame without a build id`() {
        val store = mockStore(snapshot(NativeCrashArchitecture.ARM, buildId = null))

        reporter(store).replayPreviousCrash()

        assertThat(replayedStacktrace()).isEqualTo("#00 pc 00000120  libapp.so")
        verify(exactly = 1) { store.deleteCrashFiles() }
    }

    @Test
    fun `replays marker only when snapshot parsing fails`() {
        listOf(
            IllegalStateException("parser failed"),
            UnsatisfiedLinkError("parser unavailable"),
        ).forEach(::assertSnapshotParserFailureIsSafe)
    }

    @Test
    fun `replays marker only when snapshot unwinding fails`() {
        listOf(
            IllegalStateException("unwinder failed"),
            UnsatisfiedLinkError("unwinder unavailable"),
        ).forEach(::assertSnapshotUnwinderFailureIsSafe)
    }

    @Test
    fun `does not throw when an orphan snapshot cannot be removed`() {
        val store = FileNativeCrashStore(tempDir)
        store.crashSnapshotPath.mkdirs()
        File(store.crashSnapshotPath, "child").writeText("keeps the directory non-empty")

        reporter(store).replayPreviousCrash()

        assertThat(otelTesting.logRecords).isEmpty()
        assertThat(store.crashSnapshotPath).exists()
        verify {
            Log.w(
                any<String>(),
                "Failed to delete native crash snapshot",
                any<IOException>(),
            )
        }
    }

    @Test
    fun `removes an empty directory at the marker path before the next crash`() {
        val store = FileNativeCrashStore(tempDir)
        assertThat(store.crashRecordPath.mkdir()).isTrue()
        store.crashSnapshotPath.writeText("orphan")

        reporter(store).replayPreviousCrash()

        assertThat(otelTesting.logRecords).isEmpty()
        assertCrashFilesRemoved(store)
        fileStoreWithCrashFiles()
        reporter(store).replayPreviousCrash()
        assertReplayedWithoutStacktrace()
        assertCrashFilesRemoved(store)
    }

    @Test
    fun `rejects a snapshot larger than a byte array without allocating its file size`() {
        val store = fileStoreWithCrashFiles()
        RandomAccessFile(store.crashSnapshotPath, "rw").use {
            it.setLength(Int.MAX_VALUE.toLong() + 1)
        }

        reporter(store).replayPreviousCrash()

        assertReplayedWithoutStacktrace()
        assertCrashFilesRemoved(store)
    }

    @Test
    fun `only parses snapshots with exactly one record`() {
        val store = fileStoreWithCrashFiles()
        val bytes = ByteArray(NativeCrashSnapshotLayout.RECORD_SIZE)
        val parsed = snapshot()
        mockkObject(NativeCrashSnapshotParser)
        try {
            every { NativeCrashSnapshotParser.parse(any(), crashRecord) } returns parsed
            for (size in listOf(0, bytes.size - 1, bytes.size + 1)) {
                store.crashSnapshotPath.writeBytes(bytes.copyOf(size))
                assertThat(store.readCrashSnapshot(crashRecord)).isNull()
                assertThat(store.crashSnapshotPath).doesNotExist()
            }
            verify(exactly = 0) { NativeCrashSnapshotParser.parse(any(), any()) }

            store.crashSnapshotPath.writeBytes(bytes)
            assertThat(store.readCrashSnapshot(crashRecord)).isSameAs(parsed)
            verify(exactly = 1) { NativeCrashSnapshotParser.parse(bytes, crashRecord) }
            assertThat(store.crashSnapshotPath).exists()
            assertThat(store.crashRecordPath).exists()
        } finally {
            unmockkObject(NativeCrashSnapshotParser)
        }
    }

    @Test
    fun `still removes the snapshot when marker cleanup fails`() {
        val store = FileNativeCrashStore(tempDir)
        store.crashRecordPath.mkdirs()
        File(store.crashRecordPath, "child").writeText("keeps the directory non-empty")
        store.crashSnapshotPath.writeText("snapshot")

        assertThat(store.deleteCrashFiles()).isFalse()

        assertThat(store.crashRecordPath).exists()
        assertThat(store.crashSnapshotPath).doesNotExist()
    }

    @Test
    fun `replays marker only after snapshot read retries are exhausted`() {
        val store = fileStoreWithCrashFiles()

        withUnreadableFile(store.crashSnapshotPath) {
            repeat(2) {
                assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash())
                    .isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
                assertThat(otelTesting.logRecords).isEmpty()
                assertThat(store.crashRecordPath).exists()
                assertThat(store.crashSnapshotPath).exists()
            }
            assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash())
                .isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        }

        assertReplayedWithoutStacktrace()
        assertCrashFilesRemoved(store)
        assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `alternating read failures retain both budgets across restarts`() {
        for (snapshotFirst in listOf(true, false)) {
            otelTesting.clearLogRecords()
            val store = fileStoreWithCrashFiles()
            var firstAttempt: Long? = null
            repeat(5) { index ->
                val snapshotFails = (index % 2 == 0) == snapshotFirst
                withUnreadableFile(if (snapshotFails) store.crashSnapshotPath else store.crashRecordPath) {
                    val result = reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash()
                    assertThat(result).isEqualTo(
                        if (index == 4) NativeCrashRecoveryResult.COMPLETE else NativeCrashRecoveryResult.RETRY_PENDING,
                    )
                }
                if (index < 4) {
                    val state = (store.readRecoveryState() as NativeCrashRead.Success).value
                    if (firstAttempt == null) firstAttempt = state.firstAttemptEpochMillis
                    assertThat(state.firstAttemptEpochMillis).isEqualTo(firstAttempt)
                    assertThat(otelTesting.logRecords).isEmpty()
                }
            }
            if (snapshotFirst) assertReplayedWithoutStacktrace() else assertThat(otelTesting.logRecords).isEmpty()
            assertCrashFilesRemoved(store)
            assertThat(store.readRecoveryState()).isEqualTo(NativeCrashRead.Missing)
            assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
            assertThat(otelTesting.logRecords).hasSize(if (snapshotFirst) 1 else 0)
        }
    }

    @Test
    fun `removes paired snapshot after marker read retries are exhausted`() {
        val store = fileStoreWithCrashFiles()

        withUnreadableFile(store.crashRecordPath) {
            repeat(2) {
                assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash())
                    .isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
                assertThat(store.crashRecordPath).exists()
                assertThat(store.crashSnapshotPath).exists()
            }
            assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash())
                .isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        }

        assertThat(otelTesting.logRecords).isEmpty()
        assertCrashFilesRemoved(store)
    }

    @Test
    fun `retries a temporary marker read failure without losing the crash`() {
        val store = fileStoreWithCrashFiles()
        withUnreadableFile(store.crashRecordPath) {
            assertThat(reporter(store).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.RETRY_PENDING)
            assertThat(otelTesting.logRecords).isEmpty()
        }

        assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertReplayedWithoutStacktrace()
        assertCrashFilesRemoved(store)
        assertThat(reporter(FileNativeCrashStore(tempDir)).replayPreviousCrash()).isEqualTo(NativeCrashRecoveryResult.COMPLETE)
        assertThat(otelTesting.logRecords).hasSize(1)
    }

    @Test
    fun `removes paired snapshot when marker properties are corrupt`() {
        val store = FileNativeCrashStore(tempDir)
        store.crashRecordPath.apply {
            parentFile?.mkdirs()
            writeText("signal.number=\\uZZZZ\n")
        }
        store.crashSnapshotPath.writeText("snapshot")

        reporter(store).replayPreviousCrash()

        assertThat(otelTesting.logRecords).isEmpty()
        assertCrashFilesRemoved(store)
    }

    private fun assertSnapshotParserFailureIsSafe(failure: Throwable) {
        val store = fileStoreWithCrashFiles()
        store.crashSnapshotPath.writeBytes(ByteArray(NativeCrashSnapshotLayout.RECORD_SIZE))
        mockkObject(NativeCrashSnapshotParser)
        try {
            every { NativeCrashSnapshotParser.parse(any(), any()) } throws failure
            reporter(store).replayPreviousCrash()
        } finally {
            unmockkObject(NativeCrashSnapshotParser)
        }

        assertReplayedWithoutStacktrace()
        assertCrashFilesRemoved(store)
        otelTesting.clearLogRecords()
    }

    private fun assertSnapshotUnwinderFailureIsSafe(failure: Throwable) {
        val snapshot = snapshot()
        val store = mockStore(snapshot)
        mockkObject(NativeCrashSnapshotUnwinder)
        try {
            every { NativeCrashSnapshotUnwinder.unwind(snapshot) } throws failure
            reporter(store).replayPreviousCrash()
        } finally {
            unmockkObject(NativeCrashSnapshotUnwinder)
        }

        assertReplayedWithoutStacktrace()
        verify(exactly = 1) { store.deleteCrashFiles() }
        otelTesting.clearLogRecords()
    }

    private fun fileStoreWithCrashFiles(): FileNativeCrashStore =
        FileNativeCrashStore(tempDir).also { store ->
            store.crashRecordPath.apply {
                parentFile?.mkdirs()
                writeText("signal.number=11\ntimestamp.epoch_nanos=1783598400000000000\n")
            }
            store.crashSnapshotPath.writeText("snapshot")
        }

    private fun mockStore(snapshot: NativeCrashSnapshot): NativeCrashStore =
        mockk<NativeCrashStore>(relaxed = true).also { store ->
            every { store.readContext() } returns null
            every { store.readCrashRecordForRecovery() } returns NativeCrashRead.Success(crashRecord)
            every { store.readCrashSnapshotForRecovery(crashRecord) } returns NativeCrashRead.Success(snapshot)
            every { store.readRecoveryState() } returns NativeCrashRead.Missing
            every { store.writeRecoveryState(any()) } returns true
            every { store.deleteCrashFiles() } returns true
            every { store.deleteRecoveryState() } returns true
        }

    private fun snapshot(
        architecture: NativeCrashArchitecture = NativeCrashArchitecture.ARM64,
        programCounter: ULong = 0x1120UL,
        buildId: String? = "1234abcd",
    ): NativeCrashSnapshot =
        NativeCrashSnapshot(
            architecture = architecture,
            programCounter = programCounter,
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
                        buildId = buildId,
                    ),
                ),
            stackStart = 0x8000UL,
            stack = byteArrayOf(),
        )

    private fun withUnreadableFile(
        file: File,
        block: () -> Unit,
    ) {
        val path = file.toPath()
        assumeTrue(path.fileSystem.supportedFileAttributeViews().contains("posix"))
        val permissions = Files.getPosixFilePermissions(path)
        try {
            Files.setPosixFilePermissions(path, emptySet<PosixFilePermission>())
            assumeFalse(Files.isReadable(path))
            block()
        } finally {
            if (Files.exists(path)) Files.setPosixFilePermissions(path, permissions)
        }
    }

    private fun assertReplayedWithoutStacktrace() {
        assertThat(otelTesting.logRecords).hasSize(1)
        assertThat(replayedStacktrace()).isNull()
    }

    private fun assertCrashFilesRemoved(store: FileNativeCrashStore) {
        assertThat(store.crashRecordPath).doesNotExist()
        assertThat(store.crashSnapshotPath).doesNotExist()
    }

    private fun replayedStacktrace(): String? =
        otelTesting.logRecords
            .single()
            .attributes
            .get(stringKey(EXCEPTION_STACKTRACE))

    private fun reporter(store: NativeCrashStore): NativeCrashReporter =
        NativeCrashReporter(
            store,
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns otelTesting.openTelemetry
                every { clock } returns Clock.getDefault()
            },
        )

    private companion object {
        val crashRecord = NativeCrashRecord(11, Instant.ofEpochSecond(1_783_598_400))

        @JvmField
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }
}
