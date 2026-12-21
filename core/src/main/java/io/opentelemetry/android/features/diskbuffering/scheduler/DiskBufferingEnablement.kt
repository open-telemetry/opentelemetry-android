/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.features.diskbuffering.scheduler

import io.opentelemetry.android.features.diskbuffering.DEFAULT_EXPORT_PERIOD_S
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter
import io.opentelemetry.android.internal.services.periodic.PeriodicTaskScheduler
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class DiskBufferingEnablement(
    private val signalFromDiskExporter: SignalFromDiskExporter,
    private val taskScheduler: PeriodicTaskScheduler,
    private val exportPeriod: Duration = DEFAULT_EXPORT_PERIOD_S.seconds,
    private val maxBatchesPerSignal: Int? = null,
) : ScheduleEnablement {
    private val periodicExporter = AtomicReference<PeriodicExporter?>(null)

    override fun enable() {
        val exporter = PeriodicExporter(signalFromDiskExporter, exportPeriod, maxBatchesPerSignal)
        if (periodicExporter.compareAndSet(null, exporter)) {
            taskScheduler.start(exporter)
        }
    }

    override fun disable() {
        periodicExporter.getAndSet(null)?.stop()
    }
}
