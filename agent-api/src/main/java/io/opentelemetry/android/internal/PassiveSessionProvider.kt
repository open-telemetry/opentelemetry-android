/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal

import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.context.ContextKey

/** Internal bridge for timer events. A lookup must never create, renew or rotate a session. */
interface PassiveSessionProvider : SessionProvider {
    fun snapshot(): SessionSnapshot
}

/** A null ID means there was no active session at the sample time. Do not look it up again. */
class SessionSnapshot(
    val timestamp: Long,
    val id: String?,
) {
    companion object {
        val KEY: ContextKey<SessionSnapshot> = ContextKey.named("android.session.snapshot")
    }
}
