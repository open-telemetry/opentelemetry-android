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
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.AttributesBuilder

private val CPU_KEYS = listOf(PROCESS_CPU_UTILIZATION_KEY, PROCESS_CPU_USED_TIME_KEY, PROCESS_CPU_AVAILABLE_TIME_KEY)

internal fun AttributesBuilder.putCpu(cpu: CpuReading): AttributesBuilder =
    put(PROCESS_CPU_UTILIZATION_KEY, cpu.utilization)
        .put(PROCESS_CPU_USED_TIME_KEY, cpu.usedTime)
        .put(PROCESS_CPU_AVAILABLE_TIME_KEY, cpu.availableTime)

/**
 * The manager's readings as attributes to add to telemetry, without any the telemetry already
 * [has]. The three CPU attributes are parts of one measurement, so if one is there, none is added.
 */
internal fun VitalsManager.attributes(has: (AttributeKey<*>) -> Boolean): Attributes {
    val builder = Attributes.builder()
    if (CPU_KEYS.none(has)) cpu?.let { builder.putCpu(it) }
    if (!has(PROCESS_MEMORY_USAGE_KEY)) memoryUsage?.let { builder.put(PROCESS_MEMORY_USAGE_KEY, it) }
    return builder.build()
}
