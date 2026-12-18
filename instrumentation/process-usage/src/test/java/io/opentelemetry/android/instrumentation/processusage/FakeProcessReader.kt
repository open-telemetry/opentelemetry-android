/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import java.util.concurrent.TimeUnit.MILLISECONDS

internal class FakeProcessReader(
    var time: Long = 0,
    var rss: Long? = 100L * 1024 * 1024,
) : ProcessReader {
    var rssReads = 0
    var onRssRead: () -> Unit = {}

    override fun now(): Long = time

    override fun residentSetSize(): Long? {
        rssReads++
        onRssRead()
        return rss
    }

    fun advance(millis: Long) {
        time += MILLISECONDS.toNanos(millis)
    }
}
