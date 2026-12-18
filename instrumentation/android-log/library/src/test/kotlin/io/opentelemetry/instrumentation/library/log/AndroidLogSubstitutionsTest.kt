/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.log

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.opentelemetry.android.semconv.AndroidAttributes.ANDROID_LOG_TAG_KEY
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.instrumentation.library.log.internal.LogRecordBuilderCreator
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import io.opentelemetry.semconv.ExceptionAttributes
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

internal class AndroidLogSubstitutionsTest {
    @JvmField
    @RegisterExtension
    val otel = OpenTelemetryExtension.create()

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        LogRecordBuilderCreator.configure(otel.openTelemetry)
    }

    @AfterEach
    fun tearDown() {
        LogRecordBuilderCreator.reset()
        unmockkStatic(Log::class)
    }

    @Test
    fun nullThrowablePreservesMessageSeverityAndReturnValue() {
        every { Log.v("tag", "verbose", null) } returns 1
        every { Log.d("tag", "debug", null) } returns 2
        every { Log.i("tag", "info", null) } returns 3
        every { Log.w("tag", "warn", null) } returns 4
        every { Log.e("tag", "error", null) } returns 5
        every { Log.wtf("tag", "wtf", null) } returns 6

        assertThat(AndroidLogSubstitutions.substitutionForVerbose2("tag", "verbose", null)).isEqualTo(1)
        assertThat(AndroidLogSubstitutions.substitutionForDebug2("tag", "debug", null)).isEqualTo(2)
        assertThat(AndroidLogSubstitutions.substitutionForInfo2("tag", "info", null)).isEqualTo(3)
        assertThat(AndroidLogSubstitutions.substitutionForWarn3("tag", "warn", null)).isEqualTo(4)
        assertThat(AndroidLogSubstitutions.substitutionForError2("tag", "error", null)).isEqualTo(5)
        assertThat(AndroidLogSubstitutions.substitutionForWtf3("tag", "wtf", null)).isEqualTo(6)

        assertThat(otel.logRecords.map { it.bodyValue!!.asString() }).containsExactly("verbose", "debug", "info", "warn", "error", "wtf")
        assertThat(otel.logRecords.map { it.severity })
            .containsExactly(
                Severity.TRACE,
                Severity.DEBUG,
                Severity.INFO,
                Severity.WARN,
                Severity.ERROR,
                Severity.UNDEFINED_SEVERITY_NUMBER,
            )
        otel.logRecords.forEach {
            assertThat(it.attributes.size()).isEqualTo(1)
            assertThat(it.attributes.get(ANDROID_LOG_TAG_KEY)).isEqualTo("tag")
        }
    }

    @Test
    fun nullMessagePreservesThrowable() {
        val error = IllegalStateException("missing message")
        every { Log.e(null, null, error) } returns 1

        assertThat(AndroidLogSubstitutions.substitutionForError2(null, null, error)).isEqualTo(1)

        val record = otel.logRecords.single()
        assertThat(record.bodyValue).isNull()
        assertThat(record.attributes.get(ANDROID_LOG_TAG_KEY)).isNull()
        assertThat(record.attributes.get(ExceptionAttributes.EXCEPTION_TYPE)).isEqualTo(IllegalStateException::class.qualifiedName)
        assertThat(record.attributes.get(ExceptionAttributes.EXCEPTION_STACKTRACE)).contains("missing message")
    }

    @Test
    fun nullableTwoArgumentOverloadsPreserveTheTag() {
        every { Log.w("tag", null as Throwable?) } returns 1
        every { Log.wtf("tag", null as String?) } returns 2

        assertThat(AndroidLogSubstitutions.substitutionForWarn2("tag", null)).isEqualTo(1)
        assertThat(AndroidLogSubstitutions.substitutionForWtf("tag", null)).isEqualTo(2)

        assertThat(otel.logRecords).hasSize(2)
        otel.logRecords.forEach {
            assertThat(it.bodyValue).isNull()
            assertThat(it.attributes.size()).isEqualTo(1)
            assertThat(it.attributes.get(ANDROID_LOG_TAG_KEY)).isEqualTo("tag")
        }
    }
}
