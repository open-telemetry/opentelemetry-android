/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.periodic

/**
 * Schedules periodic tasks to run in the background.
 * Implementations are responsible for starting and stopping their own execution resources.
 */
internal interface PeriodicTaskScheduler : AutoCloseable {
    /**
     * Starts executing the supplied periodic task.
     * Implementations should repeatedly execute this runnable on its period until it is stopped.
     */
    fun start(runnable: PeriodicRunnable)
}
