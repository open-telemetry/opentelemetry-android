/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.processors

import io.opentelemetry.android.internal.PassiveSessionProvider
import io.opentelemetry.android.semconv.events.AppVitalsEvent.Companion.APP_VITALS_EVENT_NAME
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord

internal class SessionIdLogRecordAppender(
    private val sessionProvider: SessionProvider,
) : LogRecordProcessor {
    @OptIn(IncubatingApi::class)
    val sessionIdKey: AttributeKey<String?> = stringKey(SESSION_ID)

    override fun onEmit(
        context: Context,
        logRecord: ReadWriteLogRecord,
    ) {
        // Recovered crashes and session-end events can describe a session that is no longer current.
        if (logRecord.getAttribute(sessionIdKey) != null) return
        val id =
            if (logRecord.eventName == APP_VITALS_EVENT_NAME && logRecord.instrumentationScopeInfo.name == "io.opentelemetry.vitals") {
                (sessionProvider as? PassiveSessionProvider)?.peekSessionId() ?: return
            } else {
                sessionProvider.getSessionId()
            }
        logRecord.setAttribute(sessionIdKey, id)
    }
}
