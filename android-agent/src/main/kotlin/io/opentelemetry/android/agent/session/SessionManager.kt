/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.session

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.internal.PassiveSessionProvider
import io.opentelemetry.android.internal.SessionSnapshot
import io.opentelemetry.android.session.Session
import io.opentelemetry.android.session.SessionObserver
import io.opentelemetry.android.session.SessionPublisher
import io.opentelemetry.sdk.common.Clock
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.time.Duration

@OptIn(Incubating::class)
internal class SessionManager(
    private val clock: Clock,
    private val sessionStorage: SessionStorage = InMemorySessionStorage(),
    private val timeoutHandler: SessionIdTimeoutHandler,
    private val idGenerator: SessionIdGenerator = DefaultSessionIdGenerator(Random.Default),
    private val maxSessionLifetime: Duration,
) : PassiveSessionProvider,
    SessionPublisher,
    SessionUserInteractionRecorder {
    private val lock = Any()

    @Volatile
    private var session: Session = invalidSession

    private var transitionInProgress = false

    private val observers = CopyOnWriteArrayList<SessionObserver>()

    override fun addObserver(observer: SessionObserver) {
        synchronized(observers) {
            observers.add(observer)
        }
    }

    override fun removeObserver(observer: SessionObserver) {
        synchronized(observers) {
            val index = observers.indexOfFirst { it === observer }
            if (index >= 0) {
                observers.removeAt(index)
            }
        }
    }

    // Lookup still creates or rotates a session, but never extends an existing session's inactivity.
    override fun getSessionId(): String = updateSession(recordUserInteraction = false) ?: invalidSession.id

    override fun snapshot(): SessionSnapshot =
        synchronized(lock) {
            val now = clock.now()
            // The inactivity check reads a monotonic clock after the wall clock above.
            if (sessionHasExpired(session, now)) SessionSnapshot(clock.now(), null) else SessionSnapshot(now, session.id)
        }

    override fun recordUserInteraction() {
        val current = session
        // Active input only refreshes its deadline; creation and rotation still use the manager lock.
        if (current !== invalidSession &&
            clock.now() - current.startTimestamp < maxSessionLifetime.inWholeNanoseconds &&
            timeoutHandler.bumpIfActive()
        ) {
            return
        }
        updateSession(recordUserInteraction = true)
    }

    /**
     * Starts a linked session. Returns false while another transition is being delivered, so
     * callers can retry after it finishes, not from within the callback that is still running.
     * A storage or observer exception propagates after the in-memory session has changed.
     */
    internal fun resetSession(): Boolean = updateSession(recordUserInteraction = false, reset = true) != null

    private fun updateSession(
        recordUserInteraction: Boolean,
        reset: Boolean = false,
    ): String? {
        val currentSession: Session
        val newSession: Session
        var startedTransition = false
        try {
            synchronized(lock) {
                currentSession = session
                if (!reset && !recordUserInteraction && !sessionHasExpired(currentSession)) {
                    return currentSession.id
                }
                if (!reset && !sessionHasExpired(currentSession)) {
                    if (recordUserInteraction) {
                        timeoutHandler.bump()
                    }
                    return currentSession.id
                }
                // Finish the current notification sequence before allowing another rotation.
                if (transitionInProgress) {
                    return if (reset) null else currentSession.id
                }
                newSession = SessionImpl(idGenerator.generateSessionId(), clock.now())
                startedTransition = true
                transitionInProgress = true
                session = newSession
                timeoutHandler.bump()
            }
            val previousSession =
                if (currentSession === invalidSession) {
                    readPreviousSession()
                } else {
                    currentSession
                }
            sessionStorage.save(newSession)
            notifyObserversOfSessionUpdate(currentSession, newSession, previousSession)
            return newSession.id
        } finally {
            if (startedTransition) {
                synchronized(lock) {
                    transitionInProgress = false
                }
            }
        }
    }

    private fun notifyObserversOfSessionUpdate(
        currentSession: Session,
        newSession: Session,
        previousSession: Session,
    ) {
        observers.forEach {
            it.onSessionEnded(currentSession)
            it.onSessionStarted(newSession, previousSession)
        }
    }

    private fun readPreviousSession(): Session {
        val previous = sessionStorage.getPreviousSession() ?: return invalidSession
        val id = previous.id
        return if (id.isEmpty()) invalidSession else SessionImpl(id, previous.startTimestamp)
    }

    private fun sessionHasExpired(
        session: Session,
        now: Long = clock.now(),
    ): Boolean {
        if (session === invalidSession) {
            return true
        }
        val elapsedTime = now - session.startTimestamp
        return elapsedTime >= maxSessionLifetime.inWholeNanoseconds || timeoutHandler.hasTimedOut()
    }

    companion object {
        @OptIn(Incubating::class)
        @JvmStatic
        fun create(
            timeoutHandler: SessionIdTimeoutHandler,
            sessionConfig: SessionConfig,
            clock: Clock,
            sessionStorage: SessionStorage = InMemorySessionStorage(),
        ): SessionManager =
            SessionManager(
                timeoutHandler = timeoutHandler,
                maxSessionLifetime = sessionConfig.maxLifetime,
                clock = clock,
                sessionStorage = sessionStorage,
            )
    }
}
