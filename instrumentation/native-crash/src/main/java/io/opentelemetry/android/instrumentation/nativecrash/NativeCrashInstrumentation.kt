/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.nativecrash

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.Log
import com.google.auto.service.AutoService
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryPhase.ABANDONED
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryPhase.CLEANUP
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryPhase.DELIVERY_CLAIMED
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryPhase.MARKER_READ
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryPhase.SNAPSHOT_READ
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryResult.COMPLETE
import io.opentelemetry.android.instrumentation.nativecrash.NativeCrashRecoveryResult.RETRY_PENDING
import io.opentelemetry.android.semconv.internal.SemconvCompat.Companion.map
import io.opentelemetry.android.session.Session
import io.opentelemetry.android.session.SessionObserver
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.android.session.SessionPublisher
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.AttributesBuilder
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_MESSAGE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_TYPE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.OsAttributes.OS_NAME
import io.opentelemetry.kotlin.semconv.OsAttributes.OS_VERSION
import io.opentelemetry.kotlin.semconv.ServiceAttributes.SERVICE_VERSION
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.util.Properties
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Entry point for replaying native crashes captured by a previous app process. */
@AutoService(AndroidInstrumentation::class)
class NativeCrashInstrumentation internal constructor(
    private val storageFactory: (Context) -> NativeCrashStorage = { context ->
        NativeCrashStorage(File(context.filesDir, "opentelemetry/native-crash"))
    },
    private val capture: NativeCrashCapture = processCapture,
    private val signalHandlerInstaller: NativeSignalHandlerInstaller = JniNativeSignalHandlerInstaller(),
    private val replayExecutor: Executor = Executors.newSingleThreadExecutor(),
) : AndroidInstrumentation {
    override val name: String = "native-crash"

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val applicationContext = context.applicationContext
        val observer = capture.begin(openTelemetryRum)
        capture.execute {
            if (!observer.active) return@execute
            val storage =
                try {
                    storageFactory(applicationContext)
                } catch (error: Exception) {
                    Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to prepare native crash storage", error)
                    return@execute
                }
            installCapture(storage.currentStore, applicationContext, openTelemetryRum, observer)
            replayExecutor.execute replay@{
                if (!observer.active) return@replay
                storage.replayPreviousCrashes { store ->
                    if (observer.active) NativeCrashReporter(store, openTelemetryRum).replayPreviousCrash()
                }
            }
        }
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        capture.end(openTelemetryRum)
    }

    private fun installCapture(
        store: NativeCrashStore,
        applicationContext: Context,
        openTelemetryRum: OpenTelemetryRum,
        observer: NativeCrashSessionObserver,
    ) {
        val sessionProvider = openTelemetryRum.sessionProvider
        val crashContext = applicationContext.currentCrashContext { observer.readSession(sessionProvider) }
        if (!observer.active) return
        if (!store.writeContext(crashContext)) {
            Log.w(
                RumConstants.OTEL_RUM_LOG_TAG,
                "Could not persist the initial native crash context",
            )
            return
        }

        observer.attachStore(store, crashContext)
        observer.subscribe(sessionProvider)

        // Subscribe before the second read so a rotation during initial persistence is not lost.
        observer.readSession(sessionProvider)
        if (!observer.installHandler(signalHandlerInstaller) && observer.active) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to install native crash signal handler")
        }
    }

    private companion object {
        val processCapture = NativeCrashCapture(Executors.newSingleThreadExecutor())
    }
}

// The handler lives for the process. Transfer its session before returning to the app,
// independently of the serialized file writes.
internal class NativeCrashCapture(
    worker: Executor,
) : Executor by worker {
    private var owner: OpenTelemetryRum? = null
    private var observer: NativeCrashSessionObserver? = null
    private var installedHandler: NativeSignalHandlerInstaller? = null

    fun begin(rum: OpenTelemetryRum): NativeCrashSessionObserver {
        val next: NativeCrashSessionObserver
        val handoff: Boolean
        val previous =
            synchronized(this) {
                val retired = retire()
                handoff = installedHandler != null
                next = NativeCrashSessionObserver(executor = this, handler = installedHandler)
                owner = rum
                observer = next
                retired
            }
        previous?.let { execute(it::unsubscribe) }
        if (handoff) {
            next.subscribe(rum.sessionProvider)
            next.readSession(rum.sessionProvider)
        }
        return next
    }

    fun end(rum: OpenTelemetryRum) {
        val retired = synchronized(this) { if (rum === owner) retire() else null }
        retired?.let { execute(it::unsubscribe) }
    }

    private fun retire(): NativeCrashSessionObserver? {
        val previous = observer ?: return null
        installedHandler = previous.stop()
        owner = null
        observer = null
        return previous
    }
}

internal fun interface NativeSignalHandlerInstaller {
    fun prepare(crashRecordPath: File): Boolean = true

    fun install(
        crashRecordPath: File,
        crashSnapshotPath: File,
        sessionId: String?,
    ): Boolean

    fun updateSession(sessionId: String) {}
}

internal class JniNativeSignalHandlerInstaller(
    private val loadLibrary: (String) -> Unit = System::loadLibrary,
    private val nativeInstall: (String, String, ByteArray?) -> Boolean = NativeCrashJni::installWithSession,
    private val nativeUpdate: (ByteArray?, Boolean) -> Unit = NativeCrashJni::updateSession,
    private val encodeSession: (String?) -> ByteArray = ::sessionMarkerProperty,
) : NativeSignalHandlerInstaller {
    override fun prepare(crashRecordPath: File): Boolean {
        if (!prepareCrashRecordDirectory(crashRecordPath)) {
            return false
        }
        return runCatching {
            loadLibrary(NATIVE_LIBRARY_NAME)
            // Resolve the update entry point before enabling capture, without touching a live handler.
            nativeUpdate(null, true)
            true
        }.onFailure { error ->
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to load native crash signal handler", error)
        }.getOrDefault(false)
    }

    override fun install(
        crashRecordPath: File,
        crashSnapshotPath: File,
        sessionId: String?,
    ): Boolean =
        runCatching {
            nativeInstall(crashRecordPath.absolutePath, crashSnapshotPath.absolutePath, propertyOrNull(sessionId))
        }.onFailure { error ->
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to install native crash signal handler", error)
        }.getOrDefault(false)

    override fun updateSession(sessionId: String) = nativeUpdate(propertyOrNull(sessionId), false)

    private fun propertyOrNull(sessionId: String?): ByteArray? =
        try {
            encodeSession(sessionId)
        } catch (_: OutOfMemoryError) {
            // A null update clears the old ID without allocating or throwing out of the session callback.
            null
        }

    private companion object {
        const val NATIVE_LIBRARY_NAME = "otel_android_native_crash"
    }
}

internal fun prepareCrashRecordDirectory(crashRecordPath: File): Boolean {
    val directory = crashRecordPath.parentFile ?: return false
    return runCatching {
        directory.isDirectory || directory.mkdirs() || directory.isDirectory
    }.onFailure { error ->
        Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to prepare native crash marker directory", error)
    }.getOrDefault(false)
}

internal class NativeCrashSessionObserver(
    private var store: NativeCrashStore? = null,
    private var crashContext: NativeCrashContext? = null,
    private val executor: Executor,
    private var handler: NativeSignalHandlerInstaller? = null,
) : SessionObserver {
    @Volatile var active = true
        private set
    private var latestSession: String? = null
    private var callbackVersion = 0L
    private var subscriptionStarted = false
    private var publisher: SessionPublisher? = null

    fun subscribe(provider: SessionProvider) {
        if (provider !is SessionPublisher) return
        synchronized(this) {
            if (!active || subscriptionStarted) return
            subscriptionStarted = true
        }
        try {
            provider.addObserver(this)
        } catch (error: RuntimeException) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to subscribe to native crash session changes", error)
        }
        synchronized(this) {
            if (active) {
                publisher = provider
                return
            }
        }
        executor.execute { removeFrom(provider) }
    }

    fun unsubscribe() {
        val registered = synchronized(this) { publisher.also { publisher = null } }
        if (registered != null) removeFrom(registered)
    }

    private fun removeFrom(registered: SessionPublisher) {
        try {
            registered.removeObserver(this)
        } catch (_: IncompatibleClassChangeError) {
            // Released session libraries without removeObserver may retain this now-inactive observer.
        } catch (error: RuntimeException) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to remove the retired native crash session observer", error)
        }
    }

    fun readSession(provider: SessionProvider): String? {
        val before =
            synchronized(this) {
                if (!active) return null
                callbackVersion
            }
        // SessionManager updates the ID before notifying. A callback during the lookup can still be newer.
        val id = provider.readCrashSession()
        return synchronized(this) {
            if (!active || before != callbackVersion) return@synchronized latestSession
            if (!id.isNullOrBlank() && id != latestSession) publishSession(id)
            latestSession
        }
    }

    @Synchronized
    fun attachStore(
        store: NativeCrashStore,
        context: NativeCrashContext,
    ) {
        if (!active) return
        this.store = store
        crashContext = context
        val known = latestSession ?: return
        if (known.takeIf(String::isNotBlank) != context.sessionId) queueWrite(known)
    }

    @Synchronized
    fun stop(): NativeSignalHandlerInstaller? {
        active = false
        val installed = handler
        installed?.updateSession("")
        handler = null
        store = null
        crashContext = null
        latestSession = null
        return installed
    }

    fun installHandler(installer: NativeSignalHandlerInstaller): Boolean {
        val target = synchronized(this) { store } ?: return false
        if (!installer.prepare(target.crashRecordPath)) return false
        synchronized(this) {
            if (!active) return false
            val id = latestSession ?: crashContext?.sessionId
            val installed = installer.install(target.crashRecordPath, target.crashSnapshotPath, id)
            if (installed) handler = installer
            return installed
        }
    }

    @Synchronized
    override fun onSessionStarted(
        newSession: Session,
        previousSession: Session,
    ) {
        if (!active) return
        callbackVersion++
        publishSession(newSession.id)
    }

    private fun publishSession(id: String) {
        latestSession = id
        handler?.updateSession(id)
        queueWrite(id)
    }

    private fun queueWrite(id: String) {
        val store = store ?: return
        val context = crashContext ?: return
        executor.execute {
            if (active) store.writeContext(context.copy(sessionId = id))
        }
    }

    override fun onSessionEnded(session: Session) {}
}

internal class NativeCrashReporter(
    private val store: NativeCrashStore,
    private val openTelemetryRum: OpenTelemetryRum,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    fun replayPreviousCrash(): NativeCrashRecoveryResult =
        synchronized(processRecoveryLock) {
            try {
                recover()
            } catch (error: Exception) {
                abandonUnexpectedFailure(error)
            } catch (error: LinkageError) {
                abandonUnexpectedFailure(error)
            }
        }

    private fun recover(): NativeCrashRecoveryResult {
        val state =
            when (val stateRead = store.readRecoveryState()) {
                is NativeCrashRead.Success -> stateRead.value
                NativeCrashRead.Missing -> null
                NativeCrashRead.Malformed -> return discardUnreadableState()
                NativeCrashRead.Failed -> return recoverFailedStateRead()
            }
        return when (val markerRead = store.readCrashRecordForRecovery()) {
            is NativeCrashRead.Success -> recover(markerRead.value, state)

            NativeCrashRead.Missing,
            NativeCrashRead.Malformed,
            -> cleanup(state?.asCleanup() ?: newState(CLEANUP))

            NativeCrashRead.Failed -> recoverMarkerFailure(state)
        }
    }

    private fun recover(
        record: NativeCrashRecord,
        state: NativeCrashRecoveryState?,
    ): NativeCrashRecoveryResult {
        if (state != null && state.appliesTo(record)) {
            when (state.phase) {
                DELIVERY_CLAIMED,
                CLEANUP,
                -> return cleanup(state.asCleanup())

                ABANDONED -> return cleanupAbandoned(state, record)

                else -> Unit
            }
        }

        val snapshot =
            when (val snapshotRead = store.readCrashSnapshotForRecovery(record)) {
                is NativeCrashRead.Success -> {
                    snapshotRead.value
                }

                NativeCrashRead.Missing,
                NativeCrashRead.Malformed,
                -> {
                    null
                }

                NativeCrashRead.Failed -> {
                    val retry = nextRetry(SNAPSHOT_READ, state, record)
                    if (!retry.isExhausted()) {
                        return persistRetry(retry)
                    }
                    null
                }
            }

        val claim = newState(DELIVERY_CLAIMED, record, state)
        if (!store.writeRecoveryState(claim)) {
            return abandon(claim)
        }
        try {
            replay(record, store.readContext(), snapshot)
        } catch (error: Exception) {
            logReplayFailure(error)
        } catch (error: LinkageError) {
            logReplayFailure(error)
        }
        return cleanup(claim)
    }

    private fun replay(
        record: NativeCrashRecord,
        crashContext: NativeCrashContext?,
        snapshot: NativeCrashSnapshot?,
    ) {
        val attributes = Attributes.builder()
        attributes.put(stringKey(EXCEPTION_TYPE), record.signalName)
        attributes.put(
            stringKey(EXCEPTION_MESSAGE),
            "Native crash signal ${record.signalName} (${record.signalNumber})",
        )
        snapshot
            ?.let(::recoverFrames)
            ?.takeIf { it.isNotEmpty() }
            ?.let { attributes.put(stringKey(EXCEPTION_STACKTRACE), it.toStackTrace(snapshot.architecture)) }
        crashContext?.addTo(attributes)
        // Legacy markers have no session field. New markers describe the instant of the signal.
        record.sessionId?.let { attributes.put(stringKey(SESSION_ID), it) }

        openTelemetryRum.openTelemetry.logsBridge
            .loggerBuilder("io.opentelemetry.native-crash")
            .build()
            .logRecordBuilder()
            .setEventName(map("app.crash"))
            .setTimestamp(record.timestamp)
            .setAllAttributes(attributes.build())
            .emit()
    }

    private fun recoverFrames(snapshot: NativeCrashSnapshot): List<NativeCrashFrame> =
        try {
            NativeCrashSnapshotUnwinder.unwind(snapshot)
        } catch (error: Exception) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to unwind native crash snapshot", error)
            emptyList()
        } catch (error: LinkageError) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to unwind native crash snapshot", error)
            emptyList()
        }

    private fun List<NativeCrashFrame>.toStackTrace(architecture: NativeCrashArchitecture): String =
        mapIndexed { index, frame ->
            buildString {
                append("#${index.toString().padStart(2, '0')} pc ")
                append(frame.moduleRelativeAddress.toString(16).padStart(architecture.pointerSize * 2, '0'))
                append("  ${frame.moduleName}")
                frame.buildId?.let { append(" (BuildId: $it)") }
            }
        }.joinToString("\n")

    private fun recoverMarkerFailure(state: NativeCrashRecoveryState?): NativeCrashRecoveryResult {
        if (state?.phase == ABANDONED) {
            return COMPLETE
        }
        if (state?.phase == DELIVERY_CLAIMED || state?.phase == CLEANUP) {
            return cleanup(state.asCleanup())
        }
        val retry = nextRetry(MARKER_READ, state)
        return if (retry.isExhausted(MARKER_READ)) abandon(retry) else persistRetry(retry)
    }

    private fun recoverFailedStateRead(): NativeCrashRecoveryResult =
        when (store.readCrashRecordForRecovery()) {
            is NativeCrashRead.Success,
            NativeCrashRead.Failed,
            -> RETRY_PENDING

            NativeCrashRead.Missing,
            NativeCrashRead.Malformed,
            -> cleanup(newState(CLEANUP))
        }

    private fun nextRetry(
        phase: NativeCrashRecoveryPhase,
        state: NativeCrashRecoveryState?,
        record: NativeCrashRecord? = null,
    ): NativeCrashRecoveryState {
        // A later marker failure must not erase the snapshot count or known crash identity.
        if (phase == MARKER_READ && state?.phase == SNAPSHOT_READ) {
            return state.copy(markerReadAttempts = state.markerReadAttempts.coerceAtMost(MAX_ATTEMPTS - 1) + 1)
        }
        val matching =
            state?.takeIf {
                it.phase == phase &&
                    ((record == null && !it.hasIdentity()) || (record != null && it.matches(record)))
            }
        val retry =
            matching ?: newState(phase, record, state).copy(
                markerReadAttempts =
                    state?.takeIf { it.phase == MARKER_READ && record != null && it.appliesTo(record) }?.attempts ?: 0,
            )
        return retry.copy(attempts = retry.attempts.coerceAtMost(MAX_ATTEMPTS - 1) + 1)
    }

    private fun persistRetry(state: NativeCrashRecoveryState): NativeCrashRecoveryResult =
        if (store.writeRecoveryState(state)) RETRY_PENDING else abandon(state)

    private fun cleanup(state: NativeCrashRecoveryState): NativeCrashRecoveryResult {
        if (store.deleteCrashFiles() && store.deleteRecoveryState()) {
            return COMPLETE
        }
        val retry = state.asCleanup().copy(attempts = state.attempts.coerceAtMost(MAX_ATTEMPTS - 1) + 1)
        return if (retry.isExhausted()) abandon(retry) else persistRetry(retry)
    }

    private fun abandon(state: NativeCrashRecoveryState): NativeCrashRecoveryResult {
        store.writeRecoveryState(state.copy(phase = ABANDONED))
        val crashFilesDeleted = store.deleteCrashFiles()
        if (crashFilesDeleted) {
            store.deleteRecoveryState()
        }
        return COMPLETE
    }

    private fun cleanupAbandoned(
        state: NativeCrashRecoveryState,
        record: NativeCrashRecord? = null,
    ): NativeCrashRecoveryResult {
        if (record != null && !state.hasIdentity()) {
            store.writeRecoveryState(
                newState(ABANDONED, record, state).copy(attempts = state.attempts),
            )
        }
        if (store.deleteCrashFiles()) {
            store.deleteRecoveryState()
        }
        return COMPLETE
    }

    private fun discardUnreadableState(): NativeCrashRecoveryResult = abandon(newState(ABANDONED))

    private fun abandonUnexpectedFailure(error: Throwable): NativeCrashRecoveryResult {
        logReplayFailure(error)
        return abandon(newState(ABANDONED))
    }

    private fun newState(
        phase: NativeCrashRecoveryPhase,
        record: NativeCrashRecord? = null,
        previousState: NativeCrashRecoveryState? = null,
    ): NativeCrashRecoveryState =
        NativeCrashRecoveryState.create(
            phase,
            previousState
                ?.takeIf { record == null || it.appliesTo(record) }
                ?.firstAttemptEpochMillis ?: nowMillis().coerceAtLeast(1),
            record,
        )

    private fun NativeCrashRecoveryState.asCleanup(): NativeCrashRecoveryState =
        copy(
            phase = CLEANUP,
            attempts = if (phase == CLEANUP || phase == ABANDONED) attempts else 0,
            markerReadAttempts = 0,
        )

    private fun NativeCrashRecoveryState.isExhausted(failedPhase: NativeCrashRecoveryPhase = phase): Boolean {
        val now = nowMillis()
        val failures = if (failedPhase == MARKER_READ && phase == SNAPSHOT_READ) markerReadAttempts else attempts
        return failures >= MAX_ATTEMPTS ||
            (now >= firstAttemptEpochMillis && now - firstAttemptEpochMillis >= MAX_RETRY_AGE_MILLIS)
    }

    private fun logReplayFailure(error: Throwable) {
        Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to replay native crash", error)
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val MAX_RETRY_AGE_MILLIS = 24 * 60 * 60 * 1_000L
        val processRecoveryLock = Any()
    }
}

internal interface NativeCrashStore {
    val crashRecordPath: File

    val crashSnapshotPath: File

    fun readCrashRecord(): NativeCrashRecord?

    fun readCrashRecordForRecovery(): NativeCrashRead<NativeCrashRecord>

    fun readCrashSnapshot(record: NativeCrashRecord): NativeCrashSnapshot?

    fun readCrashSnapshotForRecovery(record: NativeCrashRecord): NativeCrashRead<NativeCrashSnapshot>

    fun readRecoveryState(): NativeCrashRead<NativeCrashRecoveryState>

    /**
     * Returns true only after a valid state is replaced, synced and closed successfully.
     * Invalid states leave the stored state unchanged. An I/O failure can return false after
     * replacement, so false does not mean the new state is absent or the previous state is intact.
     */
    fun writeRecoveryState(state: NativeCrashRecoveryState): Boolean

    fun deleteCrashSnapshot(): Boolean

    fun deleteCrashFiles(): Boolean

    fun deleteRecoveryState(): Boolean

    fun readContext(): NativeCrashContext?

    fun writeContext(context: NativeCrashContext): Boolean
}

internal class FileNativeCrashStore(
    private val directory: File,
) : NativeCrashStore {
    private val writeLock = Any()
    private val contextPath = File(directory, "native-crash-context.properties")
    private val recoveryStatePath = File(directory, "native-crash-recovery.properties")
    override val crashRecordPath = File(directory, "native-crash-record.properties")
    override val crashSnapshotPath = File(directory, "native-crash-snapshot.bin")

    override fun readCrashRecord(): NativeCrashRecord? {
        if (!crashRecordPath.isFile) return null
        val result = readCrashRecordForRecovery()
        if (result is NativeCrashRead.Success) return result.value
        if (result != NativeCrashRead.Missing) deleteCrashFiles()
        return null
    }

    override fun readCrashRecordForRecovery(): NativeCrashRead<NativeCrashRecord> {
        val properties =
            try {
                if (!crashRecordPath.isFile) return if (crashRecordPath.exists()) NativeCrashRead.Malformed else NativeCrashRead.Missing
                crashRecordPath.readProperties()
            } catch (error: IllegalArgumentException) {
                return NativeCrashRead.Malformed
            } catch (error: IOException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash marker", error)
                return NativeCrashRead.Failed
            } catch (error: SecurityException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash marker", error)
                return NativeCrashRead.Failed
            }
        return properties.toCrashRecordOrNull()?.let { NativeCrashRead.Success(it) }
            ?: NativeCrashRead.Malformed
    }

    override fun readCrashSnapshot(record: NativeCrashRecord): NativeCrashSnapshot? {
        if (!crashSnapshotPath.isFile) return null
        val result =
            try {
                readCrashSnapshotForRecovery(record)
            } catch (error: Exception) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash snapshot", error)
                NativeCrashRead.Failed
            } catch (error: LinkageError) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash snapshot", error)
                NativeCrashRead.Failed
            }
        if (result is NativeCrashRead.Success) return result.value
        if (result != NativeCrashRead.Missing) deleteCrashSnapshot()
        return null
    }

    override fun readCrashSnapshotForRecovery(record: NativeCrashRecord): NativeCrashRead<NativeCrashSnapshot> {
        val bytes =
            try {
                if (!crashSnapshotPath.isFile) return if (crashSnapshotPath.exists()) NativeCrashRead.Malformed else NativeCrashRead.Missing
                DataInputStream(FileInputStream(crashSnapshotPath)).use { input ->
                    val bytes = ByteArray(NativeCrashSnapshotLayout.RECORD_SIZE)
                    input.readFully(bytes)
                    if (input.read() != -1) return NativeCrashRead.Malformed
                    bytes
                }
            } catch (error: EOFException) {
                return NativeCrashRead.Malformed
            } catch (error: IOException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash snapshot", error)
                return NativeCrashRead.Failed
            } catch (error: SecurityException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash snapshot", error)
                return NativeCrashRead.Failed
            }
        return try {
            NativeCrashSnapshotParser.parse(bytes, record)?.let { NativeCrashRead.Success(it) }
                ?: NativeCrashRead.Malformed
        } catch (error: Exception) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to parse native crash snapshot", error)
            NativeCrashRead.Malformed
        } catch (error: LinkageError) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to parse native crash snapshot", error)
            NativeCrashRead.Malformed
        }
    }

    override fun readRecoveryState(): NativeCrashRead<NativeCrashRecoveryState> {
        val properties =
            try {
                if (!recoveryStatePath.isFile) return if (recoveryStatePath.exists()) NativeCrashRead.Malformed else NativeCrashRead.Missing
                recoveryStatePath.readProperties()
            } catch (error: IllegalArgumentException) {
                return NativeCrashRead.Malformed
            } catch (error: IOException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash recovery state", error)
                return NativeCrashRead.Failed
            } catch (error: SecurityException) {
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read native crash recovery state", error)
                return NativeCrashRead.Failed
            }
        return properties.toRecoveryStateOrNull()?.let { NativeCrashRead.Success(it) }
            ?: NativeCrashRead.Malformed
    }

    override fun writeRecoveryState(state: NativeCrashRecoveryState): Boolean =
        synchronized(writeLock) {
            state.isValid() && writeRecoveryStateFile(state.toProperties())
        }

    override fun deleteCrashSnapshot(): Boolean = deleteFile(crashSnapshotPath, "native crash snapshot")

    override fun deleteCrashFiles(): Boolean {
        val markerDeleted = deleteFile(crashRecordPath, "native crash marker")
        val snapshotDeleted = deleteCrashSnapshot()
        return markerDeleted && snapshotDeleted
    }

    override fun deleteRecoveryState(): Boolean = deleteFile(recoveryStatePath, "native crash recovery state")

    override fun readContext(): NativeCrashContext? {
        val properties = runCatching { contextPath.readProperties() }.getOrNull() ?: return null
        return properties.toCrashContextOrNull()
    }

    override fun writeContext(context: NativeCrashContext): Boolean =
        synchronized(writeLock) {
            runCatching {
                directory.mkdirs()
                val properties = Properties()
                properties.setIfNotNull(SESSION_ID, context.sessionId)
                properties.setIfNotNull(SERVICE_VERSION, context.serviceVersion)
                properties.setIfNotNull(OS_NAME, context.osName)
                properties.setIfNotNull(OS_VERSION, context.osVersion)
                val temporaryPath = File(directory, "${contextPath.name}.tmp")
                try {
                    FileOutputStream(temporaryPath).use { properties.store(it, null) }
                    val replaced =
                        temporaryPath.renameTo(contextPath) ||
                            (contextPath.isFile && contextPath.delete() && temporaryPath.renameTo(contextPath))
                    if (!replaced) {
                        throw IOException("Failed to replace native crash context")
                    }
                } finally {
                    temporaryPath.delete()
                }
            }.onFailure { error ->
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to persist native crash context", error)
            }.isSuccess
        }

    private fun Properties.toCrashRecordOrNull(): NativeCrashRecord? {
        return runCatching {
            val signalNumber =
                getProperty(SIGNAL_NUMBER_KEY)
                    ?.toIntOrNull()
                    ?.takeIf { it > 0 }
                    ?: return null
            val timestamp =
                getProperty(TIMESTAMP_EPOCH_NANOS_KEY)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0 }
                    ?.toInstant()
                    ?: return null
            NativeCrashRecord(
                signalNumber = signalNumber,
                timestamp = timestamp,
                sessionId = getProperty(SESSION_ID),
            )
        }.getOrNull()
    }

    private fun Properties.toCrashContextOrNull(): NativeCrashContext? {
        val context =
            NativeCrashContext(
                sessionId = nonBlankProperty(SESSION_ID),
                serviceVersion = nonBlankProperty(SERVICE_VERSION),
                osName = nonBlankProperty(OS_NAME),
                osVersion = nonBlankProperty(OS_VERSION),
            )
        return context.takeUnless { it.isEmpty() }
    }

    private fun Properties.toRecoveryStateOrNull(): NativeCrashRecoveryState? {
        if (getProperty(RECOVERY_VERSION_KEY) != RECOVERY_VERSION.toString()) return null
        val phase =
            getProperty(RECOVERY_PHASE_KEY)
                ?.let { value -> NativeCrashRecoveryPhase.entries.firstOrNull { it.name == value } }
                ?: return null
        val attempts = getProperty(RECOVERY_ATTEMPTS_KEY)?.toIntOrNull() ?: return null
        val markerReadAttempts =
            if (containsKey(RECOVERY_MARKER_ATTEMPTS_KEY)) getProperty(RECOVERY_MARKER_ATTEMPTS_KEY)?.toIntOrNull() ?: return null else 0
        val firstAttempt = getProperty(RECOVERY_FIRST_ATTEMPT_KEY)?.toLongOrNull() ?: return null
        val signalNumber = getProperty(SIGNAL_NUMBER_KEY)?.toIntOrNull()
        val timestampSecond = getProperty(RECOVERY_TIMESTAMP_SECOND_KEY)?.toLongOrNull()
        val timestampNano = getProperty(RECOVERY_TIMESTAMP_NANO_KEY)?.toIntOrNull()
        val presentIdentityFields =
            listOf(SIGNAL_NUMBER_KEY, RECOVERY_TIMESTAMP_SECOND_KEY, RECOVERY_TIMESTAMP_NANO_KEY).count { containsKey(it) }
        val identityFields = listOf(signalNumber, timestampSecond, timestampNano).count { it != null }
        if (presentIdentityFields != identityFields) return null
        return NativeCrashRecoveryState(
            phase = phase,
            attempts = attempts,
            firstAttemptEpochMillis = firstAttempt,
            signalNumber = signalNumber,
            timestampEpochSecond = timestampSecond,
            timestampNano = timestampNano,
            markerReadAttempts = markerReadAttempts,
        ).takeIf { it.isValid() }
    }

    private fun NativeCrashRecoveryState.toProperties(): Properties =
        Properties().also { properties ->
            properties.setProperty(RECOVERY_VERSION_KEY, RECOVERY_VERSION.toString())
            properties.setProperty(RECOVERY_PHASE_KEY, phase.name)
            properties.setProperty(RECOVERY_ATTEMPTS_KEY, attempts.toString())
            properties.setProperty(RECOVERY_MARKER_ATTEMPTS_KEY, markerReadAttempts.toString())
            properties.setProperty(RECOVERY_FIRST_ATTEMPT_KEY, firstAttemptEpochMillis.toString())
            signalNumber?.let { properties.setProperty(SIGNAL_NUMBER_KEY, it.toString()) }
            timestampEpochSecond?.let { properties.setProperty(RECOVERY_TIMESTAMP_SECOND_KEY, it.toString()) }
            timestampNano?.let { properties.setProperty(RECOVERY_TIMESTAMP_NANO_KEY, it.toString()) }
        }

    private fun writeRecoveryStateFile(properties: Properties): Boolean =
        try {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Failed to create native crash directory")
            }
            val temporaryPath = File(directory, "${recoveryStatePath.name}.tmp")
            try {
                FileOutputStream(temporaryPath).use {
                    properties.store(it, null)
                    it.fd.sync()
                }
                val replaced = temporaryPath.renameTo(recoveryStatePath)
                if (!replaced) throw IOException("Failed to replace ${recoveryStatePath.name}")
                // Sync the rename as well as the file contents before acknowledging the claim.
                ParcelFileDescriptor.open(directory, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    Os.fsync(it.fileDescriptor)
                }
            } finally {
                temporaryPath.delete()
            }
            true
        } catch (error: Exception) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to persist native crash recovery state", error)
            false
        } catch (error: LinkageError) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to persist native crash recovery state", error)
            false
        }

    private fun deleteFile(
        file: File,
        description: String,
    ): Boolean =
        try {
            if (file.exists() && !file.delete()) throw IOException("Failed to delete $description")
            true
        } catch (error: Exception) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to delete $description", error)
            false
        } catch (error: LinkageError) {
            Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to delete $description", error)
            false
        }

    private companion object {
        const val RECOVERY_VERSION = 1
        const val SIGNAL_NUMBER_KEY = "signal.number"
        const val TIMESTAMP_EPOCH_NANOS_KEY = "timestamp.epoch_nanos"
        const val RECOVERY_VERSION_KEY = "recovery.version"
        const val RECOVERY_PHASE_KEY = "recovery.phase"
        const val RECOVERY_ATTEMPTS_KEY = "recovery.attempts"
        const val RECOVERY_MARKER_ATTEMPTS_KEY = "recovery.marker_read_attempts"
        const val RECOVERY_FIRST_ATTEMPT_KEY = "recovery.first_attempt_epoch_millis"
        const val RECOVERY_TIMESTAMP_SECOND_KEY = "recovery.timestamp_epoch_second"
        const val RECOVERY_TIMESTAMP_NANO_KEY = "recovery.timestamp_nano"
    }
}

internal data class NativeCrashRecord(
    val signalNumber: Int,
    val timestamp: Instant,
    val sessionId: String? = null,
) {
    val signalName: String =
        when (signalNumber) {
            4 -> "SIGILL"
            5 -> "SIGTRAP"
            6 -> "SIGABRT"
            7 -> "SIGBUS"
            8 -> "SIGFPE"
            11 -> "SIGSEGV"
            31 -> "SIGSYS"
            else -> "SIG$signalNumber"
        }
}

internal data class NativeCrashContext(
    val sessionId: String?,
    val serviceVersion: String?,
    val osName: String?,
    val osVersion: String?,
) {
    fun isEmpty(): Boolean =
        sessionId == null &&
            serviceVersion == null &&
            osName == null &&
            osVersion == null

    fun addTo(attributes: AttributesBuilder) {
        attributes.putIfNotNull(SESSION_ID, sessionId)
        attributes.putIfNotNull(SERVICE_VERSION, serviceVersion)
        attributes.putIfNotNull(OS_NAME, osName)
        attributes.putIfNotNull(OS_VERSION, osVersion)
    }
}

private inline fun Context.currentCrashContext(readSession: () -> String?): NativeCrashContext {
    val packageInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
    return NativeCrashContext(
        sessionId = readSession()?.takeIf { it.isNotBlank() },
        serviceVersion = packageInfo?.versionName,
        osName = "Android",
        osVersion = Build.VERSION.RELEASE,
    )
}

private fun SessionProvider.readCrashSession(): String? =
    try {
        getSessionId()
    } catch (error: RuntimeException) {
        Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to read the native crash session", error)
        null
    }

private fun AttributesBuilder.putIfNotNull(
    key: String,
    value: String?,
) {
    value?.takeIf { it.isNotBlank() }?.let { put(stringKey(key), it) }
}

private fun Properties.setIfNotNull(
    key: String,
    value: String?,
) {
    value?.takeIf { it.isNotBlank() }?.let { setProperty(key, it) }
}

private fun Properties.nonBlankProperty(key: String): String? = getProperty(key)?.takeIf { it.isNotBlank() }

private fun File.readProperties(): Properties =
    Properties().also { properties ->
        FileInputStream(this).use { properties.load(it) }
    }

private const val NANOS_PER_SECOND = 1_000_000_000L

private fun Long.toInstant(): Instant = Instant.ofEpochSecond(Math.floorDiv(this, NANOS_PER_SECOND), Math.floorMod(this, NANOS_PER_SECOND))
