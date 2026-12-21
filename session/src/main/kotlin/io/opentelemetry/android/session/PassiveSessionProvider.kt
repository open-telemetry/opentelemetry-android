/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.session

import io.opentelemetry.android.Incubating

/**
 * A source of the current session for telemetry that must not create, rotate or extend one.
 *
 * [SessionProvider.getSessionId] starts a new session when there is none or the current one has
 * expired. Passive telemetry, such as an app going to the background, uses [peekSessionId] instead.
 */
@Incubating
interface PassiveSessionProvider {
    /**
     * Returns the ID of the current session, or null if there is no session or it has expired.
     * Never starts, rotates or extends a session.
     */
    fun peekSessionId(): String?
}
