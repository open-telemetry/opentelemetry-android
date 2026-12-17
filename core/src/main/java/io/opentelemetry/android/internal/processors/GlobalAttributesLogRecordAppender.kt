/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.processors

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_AVAILABLE_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_COUNT_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_USED_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_UTILIZATION_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_BASIS_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.android.semconv.events.AppVitalsEvent.Companion.APP_VITALS_EVENT_NAME
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord
import java.util.function.Supplier

internal class GlobalAttributesLogRecordAppender(
    private val attributesSupplier: Supplier<Attributes>,
) : LogRecordProcessor {
    override fun onEmit(
        context: Context,
        logRecord: ReadWriteLogRecord,
    ) {
        val globals = attributesSupplier.get()
        if (globals.isEmpty) return
        if (logRecord.eventName == APP_VITALS_EVENT_NAME && logRecord.instrumentationScopeInfo.name == "io.opentelemetry.vitals") {
            // A periodic sample owns the entire measurement, including intentionally absent fields.
            logRecord.setAllAttributes(globals.toBuilder().removeIf { it.key in vitalsKeys }.build())
        } else {
            logRecord.setAllAttributes(globals)
        }
    }

    private companion object {
        val vitalsKeys =
            setOf(
                PROCESS_CPU_UTILIZATION_KEY.key,
                PROCESS_CPU_USED_TIME_KEY.key,
                PROCESS_CPU_AVAILABLE_TIME_KEY.key,
                PROCESS_CPU_COUNT_KEY.key,
                PROCESS_MEMORY_USAGE_KEY.key,
                PROCESS_MEMORY_BASIS_KEY.key,
            )
    }
}
