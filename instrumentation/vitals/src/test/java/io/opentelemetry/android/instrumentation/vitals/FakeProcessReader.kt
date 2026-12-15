/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.vitals

import java.util.concurrent.TimeUnit.MILLISECONDS

internal class FakeProcessReader(
    var time: Long = 0,
    var cpuTime: Long? = 0,
    var processors: Int = 4,
    var rss: Long? = 100L * 1024 * 1024,
) : ProcessReader {
    var rssReads = 0
    var onRssRead: () -> Unit = {}

    override fun now(): Long = time

    override fun cpuTime(): Long? = cpuTime

    override fun processorCount(): Int = processors

    override fun residentSetSize(): Long? {
        rssReads++
        onRssRead()
        return rss
    }

    /** Advances the clock, with the process busy for [busyMillis] CPU milliseconds meanwhile. */
    fun advance(
        millis: Long,
        busyMillis: Long = 0,
    ) {
        time += MILLISECONDS.toNanos(millis)
        cpuTime = cpuTime?.plus(MILLISECONDS.toNanos(busyMillis))
    }
}
