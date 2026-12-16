/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal

import io.opentelemetry.android.session.SessionProvider

/** Internal bridge for timer events. A lookup must never create, renew or rotate a session. */
interface PassiveSessionProvider : SessionProvider {
    fun peekSessionId(): String?
}
