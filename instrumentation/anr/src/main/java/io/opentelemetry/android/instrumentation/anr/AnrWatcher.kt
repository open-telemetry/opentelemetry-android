/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.anr

import android.os.Handler
import android.util.Log
import io.opentelemetry.android.common.RumConstants
import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.instrumentation.utils.threadIdCompat
import io.opentelemetry.android.semconv.events.DeviceAnrEvent
import io.opentelemetry.api.common.AttributeType
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.ThreadAttributes.THREAD_ID
import io.opentelemetry.kotlin.semconv.ThreadAttributes.THREAD_NAME
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

internal val DEFAULT_POLL_DURATION_NS = SECONDS.toNanos(1)

/**
 * Class that watches the ui thread for ANRs by posting
 * Runnables to the main thread. If 5 consecutive responses
 * time out, then an ANR is detected.
 *
 * @param pollDurationNs - exists for testing
 */
@OptIn(ExperimentalApi::class)
internal class AnrWatcher(
    private val uiHandler: Handler,
    private val mainThread: Thread,
    private val anrLogger: Logger,
    private val additionalExtractors: List<EventAttributesExtractor<Array<StackTraceElement>>>,
    private val pollDurationNs: Long = DEFAULT_POLL_DURATION_NS,
) : Runnable {
    private val anrCounter = AtomicInteger()

    constructor(uiHandler: Handler, mainThread: Thread, anrLogger: Logger) :
        this(uiHandler, mainThread, anrLogger, emptyList(), DEFAULT_POLL_DURATION_NS)

    // A constructor that can be called from Java
    constructor(
        uiHandler: Handler,
        mainThread: Thread,
        anrLogger: Logger,
        additionalExtractors: List<EventAttributesExtractor<Array<StackTraceElement>>>,
    ) :
        this(uiHandler, mainThread, anrLogger, additionalExtractors, DEFAULT_POLL_DURATION_NS)

    override fun run() {
        val response = CountDownLatch(1)
        if (!uiHandler.post { response.countDown() }) {
            // the main thread is probably shutting down. ignore and return.
            return
        }
        val success: Boolean
        try {
            success = response.await(pollDurationNs, TimeUnit.NANOSECONDS)
        } catch (e: InterruptedException) {
            return
        }
        if (success) {
            anrCounter.set(0)
            return
        }
        if (anrCounter.incrementAndGet() >= 5) {
            // only report once per 5s.
            anrCounter.set(0)
            try {
                val stackTrace = mainThread.stackTrace
                // a crashed process can stay alive until its crash dialog is closed
                if (!stackTrace.isHandlingUncaughtException()) {
                    emitAnrEvent(stackTrace)
                }
            } catch (e: Exception) {
                // a failure here (e.g. in a user supplied extractor) must not cancel the polling
                Log.w(RumConstants.OTEL_RUM_LOG_TAG, "Failed to emit ANR event", e)
            }
        }
    }

    @OptIn(IncubatingApi::class)
    private fun emitAnrEvent(stackTrace: Array<StackTraceElement>) {
        @Suppress("DEPRECATION")
        val id = mainThread.threadIdCompat
        val stackTraceString = stackTraceToString(stackTrace)
        val extractedAttributes =
            additionalExtractors.map { it.extract(Context.current(), stackTrace) }

        DeviceAnrEvent().emit(anrLogger) {
            setLongAttribute(THREAD_ID, id)
            setStringAttribute(THREAD_NAME, mainThread.name)
            setStringAttribute(EXCEPTION_STACKTRACE, stackTraceString)
            extractedAttributes.forEach { setAll(it) }
        }
    }

    private fun stackTraceToString(stackTrace: Array<StackTraceElement>): String {
        val stackTraceString = StringBuilder()
        for (stackTraceElement in stackTrace) {
            stackTraceString.append(stackTraceElement).append("\n")
        }
        return stackTraceString.toString()
    }
}

/**
 * The runtime starts a crashed thread's handlers from Thread.dispatchUncaughtException, or
 * directly from ThreadGroup.uncaughtException before API 26.
 */
private fun Array<StackTraceElement>.isHandlingUncaughtException(): Boolean {
    val entryPoint = lastOrNull() ?: return false
    return when (entryPoint.className) {
        "java.lang.Thread" -> entryPoint.methodName == "dispatchUncaughtException"
        "java.lang.ThreadGroup" -> entryPoint.methodName == "uncaughtException"
        else -> false
    }
}

@Suppress("UNCHECKED_CAST")
private fun AttributesMutator.setAll(attributes: Attributes) {
    attributes.forEach { key, value ->
        when (key.type) {
            AttributeType.STRING -> setStringAttribute(key.key, value as String)
            AttributeType.BOOLEAN -> setBooleanAttribute(key.key, value as Boolean)
            AttributeType.LONG -> setLongAttribute(key.key, value as Long)
            AttributeType.DOUBLE -> setDoubleAttribute(key.key, value as Double)
            AttributeType.STRING_ARRAY -> setStringListAttribute(key.key, value as List<String>)
            AttributeType.BOOLEAN_ARRAY -> setBooleanListAttribute(key.key, value as List<Boolean>)
            AttributeType.LONG_ARRAY -> setLongListAttribute(key.key, value as List<Long>)
            AttributeType.DOUBLE_ARRAY -> setDoubleListAttribute(key.key, value as List<Double>)
            else -> Unit
        }
    }
}
