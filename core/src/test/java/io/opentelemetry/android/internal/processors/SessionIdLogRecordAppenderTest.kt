/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.processors

import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.verify
import io.opentelemetry.android.internal.SessionSnapshot
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.sdk.logs.ReadWriteLogRecord
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

private const val SESSION_ID_VALUE = "0666"

@OptIn(IncubatingApi::class)
class SessionIdLogRecordAppenderTest {
    @MockK
    lateinit var sessionProvider: SessionProvider

    @MockK
    lateinit var log: ReadWriteLogRecord

    @BeforeEach
    fun setUp() {
        MockKAnnotations.init(this)
        every { sessionProvider.getSessionId() }.returns(SESSION_ID_VALUE)
        every { log.getAttribute(any<AttributeKey<String>>()) } returns null
        every { log.setAttribute(any<AttributeKey<String>>(), any<String>()) } returns log
    }

    @Test
    fun `should set sessionId as log record attribute`() {
        val underTest = SessionIdLogRecordAppender(sessionProvider)

        underTest.onEmit(Context.root(), log)

        verify { log.setAttribute(stringKey(SESSION_ID), SESSION_ID_VALUE) }
    }

    @Test
    fun `uses the sampled session even if another session has started since`() {
        val exporter = InMemoryLogRecordExporter.create()
        val provider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(SessionIdLogRecordAppender(sessionProvider))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()
        provider.use {
            val logger = it.get("io.opentelemetry.process-usage")
            for (sample in listOf(SessionSnapshot(10, "sampled"), SessionSnapshot(20, null))) {
                logger.logRecordBuilder().setContext(Context.root().with(SessionSnapshot.KEY, sample)).emit()
            }
            assertThat(exporter.finishedLogRecordItems.map { record -> record.attributes.get(stringKey(SESSION_ID)) })
                .containsExactly("sampled", null)
        }
        verify(exactly = 0) { sessionProvider.getSessionId() }
    }

    @Test
    fun `should preserve an existing sessionId attribute`() {
        every { log.getAttribute(stringKey(SESSION_ID)) } returns "persisted-session"
        val underTest = SessionIdLogRecordAppender(sessionProvider)

        underTest.onEmit(Context.root(), log)

        verify(exactly = 0) { log.setAttribute(any<AttributeKey<String>>(), any<String>()) }
    }
}
