/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.slowrendering

import android.app.Activity
import android.os.Build
import android.view.FrameMetrics
import android.view.Window
import android.view.Window.OnFrameMetricsAvailableListener
import androidx.annotation.GuardedBy
import androidx.annotation.RequiresApi
import java.util.concurrent.TimeUnit

private val NANOS_PER_MS = TimeUnit.MILLISECONDS.toNanos(1).toInt()

// rounding value adds half a millisecond, for rounding to nearest ms
private val NANOS_ROUNDING_VALUE: Int = NANOS_PER_MS / 2

@RequiresApi(api = Build.VERSION_CODES.N)
internal class PerActivityListener(
    private val activityName: String,
) : OnFrameMetricsAvailableListener {
    constructor(activity: Activity) : this(activity.componentName.flattenToShortString())

    private val lock = Any()

    @GuardedBy("lock")
    private val frameDurationHistogram: MutableMap<Int, Int> = HashMap()

    fun getActivityName(): String = activityName

    override fun onFrameMetricsAvailable(
        window: Window?,
        frameMetrics: FrameMetrics,
        dropCountSinceLastInvocation: Int,
    ) {
        val firstDrawFrame = frameMetrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME)
        if (firstDrawFrame == 1L) {
            return
        }

        val totalDurationNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
        // ignore values < 0; something must have gone wrong
        if (totalDurationNs >= 0) {
            synchronized(lock) {
                // calculation copied from FrameMetricsAggregator
                val durationMs = ((totalDurationNs + NANOS_ROUNDING_VALUE) / NANOS_PER_MS).toInt()
                val oldValue: Int = frameDurationHistogram.getOrDefault(durationMs, 0)
                frameDurationHistogram[durationMs] = (oldValue + 1)
            }
        }
    }

    fun resetMetrics(): Map<Int, Int> {
        synchronized(lock) {
            val metrics = HashMap(frameDurationHistogram)
            frameDurationHistogram.clear()
            return metrics
        }
    }
}
