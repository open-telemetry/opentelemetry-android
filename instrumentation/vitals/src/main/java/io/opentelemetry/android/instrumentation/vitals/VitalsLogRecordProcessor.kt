/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.opentelemetry.android.semconv.events.AppVitalsEvent.Companion.APP_VITALS_EVENT_NAME
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord

private const val NATIVE_CRASH_SCOPE = "io.opentelemetry.native-crash"

internal class VitalsLogRecordProcessor(
    private val manager: VitalsManager,
) : LogRecordProcessor {
    override fun onEmit(
        context: Context,
        logRecord: ReadWriteLogRecord,
    ) {
        // Native crashes are replayed on the next launch, in a different process.
        if (logRecord.instrumentationScopeInfo.name == NATIVE_CRASH_SCOPE) return
        // Missing readings on a periodic event are intentional.
        if (logRecord.eventName == APP_VITALS_EVENT_NAME && logRecord.instrumentationScopeInfo.name == VITALS_SCOPE) return
        manager.stamp(
            has = { logRecord.getAttribute(it) != null },
            putCpu = logRecord::setAttribute,
            putMemory = logRecord::setAttribute,
        )
    }
}
