/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.crash

import io.opentelemetry.android.instrumentation.common.EventAttributesExtractor
import io.opentelemetry.android.instrumentation.utils.threadIdCompat
import io.opentelemetry.android.semconv.internal.SemconvCompat.Companion.map
import io.opentelemetry.api.common.AttributeType
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_MESSAGE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_STACKTRACE
import io.opentelemetry.kotlin.semconv.ExceptionAttributes.EXCEPTION_TYPE
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.ThreadAttributes.THREAD_ID
import io.opentelemetry.kotlin.semconv.ThreadAttributes.THREAD_NAME
import java.io.PrintWriter
import java.io.StringWriter

@OptIn(ExperimentalApi::class)
internal class CrashReporter(
    additionalExtractors: List<EventAttributesExtractor<CrashDetails>>,
) {
    private val extractors: List<EventAttributesExtractor<CrashDetails>> =
        additionalExtractors.toList()

    /**
     * Silently ignores printing after a `threshold`
     */
    private class MaxLinesPrintWriter(
        sw: StringWriter,
        private val threshold: Int = 1_000,
    ) : PrintWriter(sw) {
        var stringCount = 0
        var lineCount = 0

        override fun print(s: String?) {
            if (stringCount < threshold) {
                super.print(s)
                stringCount++
            }
        }

        override fun println() {
            if (lineCount < threshold) {
                super.println()
                lineCount++
            }
        }
    }

    private var handler: CrashReportingExceptionHandler? = null

    /** Installs the crash reporting instrumentation.  */
    fun install(openTelemetry: OpenTelemetry) {
        val newHandler =
            CrashReportingExceptionHandler(
                crashProcessor = { crashDetails: CrashDetails ->
                    processCrash(openTelemetry, crashDetails)
                },
            )
        Thread.setDefaultUncaughtExceptionHandler(newHandler)
        handler = newHandler
    }

    /** Uninstalls the crash reporting instrumentation, disabling crash telemetry emission. */
    fun uninstall() {
        handler?.enabled = false
        handler = null
    }

    private fun stackTraceToTruncatedString(
        throwable: Throwable,
        truncateThreshold: Int = 1000,
    ): String {
        val stringWriter = StringWriter()
        val printWriter = MaxLinesPrintWriter(stringWriter, truncateThreshold)
        throwable.printStackTrace(printWriter)
        printWriter.flush()
        return stringWriter.toString()
    }

    @OptIn(IncubatingApi::class)
    private fun processCrash(
        openTelemetry: OpenTelemetry,
        crashDetails: CrashDetails,
    ) {
        val logger = openTelemetry.loggerProvider.getLogger("io.opentelemetry.crash")
        val throwable = crashDetails.cause
        val thread = crashDetails.thread
        val stackTrace = stackTraceToTruncatedString(throwable)
        val extractedAttributes =
            extractors.map { it.extract(Context.current(), crashDetails) }
        logger.emit(eventName = map("app.crash")) {
            setLongAttribute(THREAD_ID, thread.threadIdCompat)
            setStringAttribute(THREAD_NAME, thread.name)
            throwable.message?.let { setStringAttribute(EXCEPTION_MESSAGE, it) }
            setStringAttribute(EXCEPTION_STACKTRACE, stackTrace)
            setStringAttribute(EXCEPTION_TYPE, throwable.javaClass.name)
            extractedAttributes.forEach { setAll(it) }
        }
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
