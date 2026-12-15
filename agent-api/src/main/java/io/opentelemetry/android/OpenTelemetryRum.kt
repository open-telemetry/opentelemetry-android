/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android

import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.common.Clock

/**
 * Entrypoint for the OpenTelemetry Real User Monitoring library for Android.
 */
interface OpenTelemetryRum {
    /**
     * Get a handle to the instance of the OpenTelemetry API that this
     * instance is using for instrumentation.
     */
    val openTelemetry: OpenTelemetry

    /**
     * Get the [SessionProvider] associated with this instance.
     */
    val sessionProvider: SessionProvider

    /**
     * Get the [Clock] used by this instance for time-related operations.
     */
    @Deprecated(
        message = "Use androidClock instead, which does not expose OpenTelemetry Java SDK types.",
        replaceWith = ReplaceWith("androidClock"),
    )
    val clock: Clock

    /**
     * Get the [AndroidClock] used by this instance for time-related operations.
     */
    @Suppress("DEPRECATION")
    val androidClock: AndroidClock
        get() = SdkClockAdapter(clock)

    /**
     * Emits an event with the specified name, body, and attributes.
     *
     * Implementations of this method should define how the event is handled and recorded.
     *
     * @param eventName The name of the event to emit.
     * @param body The body of the event, typically containing additional data.
     * @param attributes The attributes associated with the event, providing metadata.
     */
    fun emitEvent(
        eventName: String,
        body: String = "",
        attributes: Attributes = Attributes.empty(),
    )

    /**
     * Immediately replaces the agent's current session with a new one linked to the previous session.
     * Existing spans and emitted logs keep their original session IDs. New spans and logs use the
     * replacement session unless their existing session ID is preserved by the configured processors.
     * Automatic expiry still applies to the replacement session. Call only before [shutdown].
     *
     * Storage and observer callbacks run synchronously on the calling thread. If one throws, the
     * exception propagates after the in-memory session has changed. Remaining callbacks are skipped
     * without retrying, so storage and session events may be incomplete. A request made while another
     * transition is being delivered returns false without queuing a replacement, including calls
     * from a session observer.
     *
     * A custom session provider cannot be replaced through this API
     * and is left unchanged.
     *
     * @return true when the replacement completes, or false for a busy transition or a no-op instance.
     * @throws IllegalStateException if this instance does not manage its own sessions, such as when
     * a custom session provider was configured.
     */
    fun startNewSession(): Boolean = error("startNewSession() requires the default session provider created by the initializer.")

    /**
     * Initiates orderly shutdown of this OpenTelemetryRum instance. After this method completes,
     * the instance should be considered invalid and no longer used.
     */
    fun shutdown()
}
