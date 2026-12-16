/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.processors

import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.internal.PassiveSessionProvider
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.SessionAttributes.SESSION_ID
import io.opentelemetry.sdk.logs.ReadWriteLogRecord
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
        every { log.eventName } returns null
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
    fun `only the vitals scope gets passive session attribution`() {
        val provider = mockk<PassiveSessionProvider>()
        every { log.eventName } returns "app.vitals"
        every { log.instrumentationScopeInfo.name } returns "io.opentelemetry.vitals"
        every { provider.peekSessionId() } returnsMany listOf("active", null)
        val appender = SessionIdLogRecordAppender(provider)
        appender.onEmit(Context.root(), log)
        appender.onEmit(Context.root(), log)
        SessionIdLogRecordAppender(sessionProvider).onEmit(Context.root(), log)
        verify(exactly = 1) { log.setAttribute(stringKey(SESSION_ID), any<String>()) }
        verify(exactly = 0) { sessionProvider.getSessionId() }

        every { log.instrumentationScopeInfo.name } returns "other"
        SessionIdLogRecordAppender(sessionProvider).onEmit(Context.root(), log)
        verify { log.setAttribute(stringKey(SESSION_ID), SESSION_ID_VALUE) }
    }

    @Test
    fun `should preserve an existing sessionId attribute`() {
        every { log.getAttribute(stringKey(SESSION_ID)) } returns "persisted-session"
        val underTest = SessionIdLogRecordAppender(sessionProvider)

        underTest.onEmit(Context.root(), log)

        verify(exactly = 0) { log.setAttribute(any<AttributeKey<String>>(), any<String>()) }
    }
}
