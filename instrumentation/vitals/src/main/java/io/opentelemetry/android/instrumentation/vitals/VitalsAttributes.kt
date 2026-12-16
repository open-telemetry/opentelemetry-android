/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_AVAILABLE_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_USED_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_UTILIZATION_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.api.common.AttributeKey

internal inline fun CpuReading.writeCpu(put: (AttributeKey<Double>, Double) -> Unit) {
    put(PROCESS_CPU_UTILIZATION_KEY, utilization)
    put(PROCESS_CPU_USED_TIME_KEY, usedTime)
    put(PROCESS_CPU_AVAILABLE_TIME_KEY, availableTime)
}

/** The CPU attributes form one measurement. Preserve the whole group if any key is present. */
internal inline fun VitalsManager.stamp(
    has: (AttributeKey<*>) -> Boolean,
    putCpu: (AttributeKey<Double>, Double) -> Unit,
    putMemory: (AttributeKey<Long>, Long) -> Unit,
) {
    if (!has(PROCESS_CPU_UTILIZATION_KEY) && !has(PROCESS_CPU_USED_TIME_KEY) && !has(PROCESS_CPU_AVAILABLE_TIME_KEY)) {
        cpu?.writeCpu(putCpu)
    }
    if (!has(PROCESS_MEMORY_USAGE_KEY)) memoryUsage?.let { putMemory(PROCESS_MEMORY_USAGE_KEY, it) }
}
