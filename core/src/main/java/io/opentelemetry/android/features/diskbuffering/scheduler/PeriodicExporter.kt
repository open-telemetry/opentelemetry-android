/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.features.diskbuffering.scheduler

import android.util.Log
import io.opentelemetry.android.common.RumConstants.OTEL_RUM_LOG_TAG
import io.opentelemetry.android.features.diskbuffering.SignalFromDiskExporter
import io.opentelemetry.android.internal.services.periodic.PeriodicRunnable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class PeriodicExporter(
    private val delegate: SignalFromDiskExporter,
    private val exportPeriod: Duration = 10.seconds,
    private val maxBatchesPerSignal: Int? = null,
) : PeriodicRunnable {
    private val stop: AtomicBoolean = AtomicBoolean(false)

    override fun period(): Duration = exportPeriod

    override fun run() {
        if (!delegate.exportSignalsFromDisk(maxBatchesPerSignal)) {
            Log.e(OTEL_RUM_LOG_TAG, "Error while exporting signals from disk.")
        }
    }

    override fun stop() {
        stop.set(true)
    }

    override fun shouldStop(): Boolean = stop.get()
}
