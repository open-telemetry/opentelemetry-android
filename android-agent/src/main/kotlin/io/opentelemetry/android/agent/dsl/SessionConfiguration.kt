/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.session.InMemorySessionStorage
import io.opentelemetry.android.agent.session.SessionStorage
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.AndroidInstrumentationLoader
import io.opentelemetry.android.instrumentation.applifecycle.AppLifecycleInstrumentation
import io.opentelemetry.android.session.SessionObserver
import io.opentelemetry.android.session.SessionProvider
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Type-safe config DSL that controls how sessions should behave.
 */
@OpenTelemetryDslMarker
@OptIn(Incubating::class)
class SessionConfiguration internal constructor(
    private val rumConfig: OtelRumConfig,
    private val instrumentationLoader: AndroidInstrumentationLoader,
) {
    /**
     * Whether the global span and log appenders should automatically inject the `session.id`
     * attribute into spans and logs. Default = true. Note that session lifecycle events, native
     * crash reports, and the `SessionIdRatioBasedSampler` will still include `session.id`.
     */
    var includeSessionId: Boolean
        get() = rumConfig.shouldIncludeSessionId()
        set(value) {
            if (value) {
                rumConfig.enableSessionId()
            } else {
                rumConfig.disableSessionId()
            }
            // Without session IDs, `background` is neither given one nor dropped for lacking one.
            instrumentationLoader
                .getByType(AppLifecycleInstrumentation::class.java)
                ?.includeSessionId = value
        }

    /**
     * The maximum duration which a session can remain open in the background before it
     * automatically expires.
     */
    var backgroundInactivityTimeout: Duration = 15.minutes

    /**
     * The maximum duration which a session can remain open before it automatically expires.
     */
    var maxLifetime: Duration = 4.hours

    /**
     * Sets a custom [SessionProvider] that controls the session ID.
     * When set, this overrides default session generation and timeout handling.
     * Implement [io.opentelemetry.android.session.PassiveSessionProvider] too, so that the
     * `background` lifecycle event reads the session without starting or rotating one.
     */
    var sessionProvider: SessionProvider? = null

    internal var sessionStorage: SessionStorage = InMemorySessionStorage()
        private set

    /**
     * Replaces the default in-memory storage without changing session generation, expiry, or
     * observers. This does not restore sessions across launches; see [SessionStorage] for the
     * startup and failure contract. If called more than once, the last storage supplied is used.
     */
    @Incubating
    fun storage(storage: SessionStorage) {
        sessionStorage = storage
    }

    private var observersList: MutableList<SessionObserver> = mutableListOf()

    internal fun getObservers(): List<SessionObserver> = observersList.toList()

    fun observers(vararg observers: SessionObserver) {
        observersList.addAll(observers)
    }
}
