/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.okhttp.websocket.internal

import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.android.semconv.WebsocketAttributes.WEBSOCKET_MESSAGE_SIZE_KEY
import io.opentelemetry.android.semconv.WebsocketAttributes.WEBSOCKET_MESSAGE_TYPE_KEY
import io.opentelemetry.android.semconv.events.WebsocketCloseEvent.Companion.WEBSOCKET_CLOSE_EVENT_NAME
import io.opentelemetry.android.semconv.events.WebsocketErrorEvent.Companion.WEBSOCKET_ERROR_EVENT_NAME
import io.opentelemetry.android.semconv.events.WebsocketMessageEvent.Companion.WEBSOCKET_MESSAGE_EVENT_NAME
import io.opentelemetry.android.semconv.events.WebsocketOpenEvent.Companion.WEBSOCKET_OPEN_EVENT_NAME
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import io.opentelemetry.semconv.HttpAttributes
import io.opentelemetry.semconv.NetworkAttributes
import io.opentelemetry.semconv.ServerAttributes
import io.opentelemetry.semconv.UrlAttributes
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.encodeUtf8
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.RegisterExtension

@ExtendWith(MockKExtension::class)
internal class WebsocketListenerWrapperTest {
    companion object {
        @JvmField
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    @MockK
    lateinit var delegateListener: WebSocketListener

    @MockK
    lateinit var webSocket: WebSocket

    private lateinit var wrapper: WebsocketListenerWrapper

    private val testRequest =
        Request
            .Builder()
            .url("https://example.com:8080/socket")
            .method("GET", null)
            .build()

    @BeforeEach
    fun setup() {
        every { webSocket.request() } returns testRequest
        WebsocketListenerWrapper.configure(otelTesting.openTelemetry)
        wrapper = WebsocketListenerWrapper(delegateListener)
    }

    @Test
    fun testOnOpenEvent() {
        val response = buildMockResponse()
        every { delegateListener.onOpen(webSocket, response) } returns Unit
        wrapper.onOpen(webSocket, response)

        val logRecords = otelTesting.logRecords
        assertThat(logRecords).hasSize(1)

        val event = logRecords[0]
        assertThat(event)
            .hasEventName(WEBSOCKET_OPEN_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket"),
                equalTo(HttpAttributes.HTTP_REQUEST_METHOD, "GET"),
                equalTo(UrlAttributes.URL_FULL, "https://example.com:8080/socket"),
                equalTo(NetworkAttributes.NETWORK_PEER_PORT, 8080L),
            )

        verify(exactly = 1) { delegateListener.onOpen(webSocket, response) }
    }

    @Test
    fun testOnMessageStringEvent() {
        val msg = "msg"
        every { delegateListener.onMessage(webSocket, msg) } returns Unit
        wrapper.onMessage(webSocket, msg)

        val logRecords = otelTesting.logRecords
        assertThat(logRecords).hasSize(1)

        val event = logRecords[0]
        assertThat(event)
            .hasEventName(WEBSOCKET_MESSAGE_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket"),
                equalTo(HttpAttributes.HTTP_REQUEST_METHOD, "GET"),
                equalTo(UrlAttributes.URL_FULL, "https://example.com:8080/socket"),
                equalTo(NetworkAttributes.NETWORK_PEER_PORT, 8080L),
                equalTo(WEBSOCKET_MESSAGE_TYPE_KEY, "text"),
                equalTo(WEBSOCKET_MESSAGE_SIZE_KEY, msg.length.toLong()),
            )

        verify(exactly = 1) { delegateListener.onMessage(webSocket, msg) }
    }

    @Test
    fun testTextMessageSizeUsesUtf8Bytes() {
        val msg = "hé界🙂"
        every { delegateListener.onMessage(webSocket, msg) } returns Unit

        wrapper.onMessage(webSocket, msg)

        assertThat(otelTesting.logRecords.single())
            .hasAttributesSatisfying(equalTo(WEBSOCKET_MESSAGE_SIZE_KEY, 10L))
    }

    @Test
    fun testTextMessageSizeCountsReplacementBytesForUnpairedSurrogates() {
        val msg = "\uD800🙂\uDC00"
        every { delegateListener.onMessage(webSocket, msg) } returns Unit

        wrapper.onMessage(webSocket, msg)

        assertThat(otelTesting.logRecords.single())
            .hasAttributesSatisfying(equalTo(WEBSOCKET_MESSAGE_SIZE_KEY, 6L))
    }

    @Test
    fun testOnMessageByteEvent() {
        val bytesMessage = "Binary data".encodeUtf8()
        every { delegateListener.onMessage(webSocket, bytesMessage) } returns Unit
        wrapper.onMessage(webSocket, bytesMessage)

        val logRecords = otelTesting.logRecords
        assertThat(logRecords).hasSize(1)

        val event = logRecords[0]
        assertThat(event)
            .hasEventName(WEBSOCKET_MESSAGE_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket"),
                equalTo(HttpAttributes.HTTP_REQUEST_METHOD, "GET"),
                equalTo(UrlAttributes.URL_FULL, "https://example.com:8080/socket"),
                equalTo(NetworkAttributes.NETWORK_PEER_PORT, 8080L),
                equalTo(WEBSOCKET_MESSAGE_TYPE_KEY, "bytes"),
                equalTo(WEBSOCKET_MESSAGE_SIZE_KEY, bytesMessage.size.toLong()),
            )

        verify(exactly = 1) { delegateListener.onMessage(webSocket, bytesMessage) }
    }

    @Test
    fun onClosingDelegatesWithoutEmittingACloseEvent() {
        val code = 1001
        val reason = "going away"
        every { delegateListener.onClosing(webSocket, code, reason) } returns Unit

        wrapper.onClosing(webSocket, code, reason)

        verify(exactly = 1) { delegateListener.onClosing(webSocket, code, reason) }
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun testOnClosedEvent() {
        val code = 1000
        val reason = "normal"
        every { delegateListener.onClosed(webSocket, code, reason) } returns Unit
        wrapper.onClosed(webSocket, code, reason)

        val logRecords = otelTesting.logRecords
        assertThat(logRecords).hasSize(1)

        val event = logRecords[0]
        assertThat(event)
            .hasEventName(WEBSOCKET_CLOSE_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket"),
                equalTo(HttpAttributes.HTTP_REQUEST_METHOD, "GET"),
                equalTo(UrlAttributes.URL_FULL, "https://example.com:8080/socket"),
                equalTo(NetworkAttributes.NETWORK_PEER_PORT, 8080L),
            )
        verify(exactly = 1) { delegateListener.onClosed(webSocket, code, reason) }
    }

    @Test
    fun testOnFailureEvent() {
        val throwable = RuntimeException("Connection failed")
        val response = buildMockResponse()
        every { delegateListener.onFailure(webSocket, throwable, response) } returns Unit
        wrapper.onFailure(webSocket, throwable, response)

        val logRecords = otelTesting.logRecords
        assertThat(logRecords).hasSize(1)

        val event = logRecords[0]
        assertThat(event)
            .hasEventName(WEBSOCKET_ERROR_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket"),
                equalTo(HttpAttributes.HTTP_REQUEST_METHOD, "GET"),
                equalTo(UrlAttributes.URL_FULL, "https://example.com:8080/socket"),
                equalTo(NetworkAttributes.NETWORK_PEER_PORT, 8080L),
            )
        verify(exactly = 1) { delegateListener.onFailure(webSocket, throwable, response) }
    }

    @Test
    fun allEventsIncludeTheCanonicalOriginalHost() {
        val request = Request.Builder().url("wss://BÜCHER.example:8443/socket").build()
        every { webSocket.request() } returns request
        val listener = WebsocketListenerWrapper(mockk(relaxed = true))
        val response = buildMockResponse()

        listener.onOpen(webSocket, response)
        listener.onMessage(webSocket, "text")
        listener.onMessage(webSocket, "bytes".encodeUtf8())
        listener.onClosed(webSocket, 1000, "closed")
        listener.onFailure(webSocket, RuntimeException("failed"), null)

        assertThat(otelTesting.logRecords).hasSize(5).allSatisfy { event ->
            assertThat(event).hasAttributesSatisfying(
                equalTo(ServerAttributes.SERVER_ADDRESS, "xn--bcher-kva.example"),
            )
        }
    }

    @Test
    fun testResetRestoresNoopLogger() {
        WebsocketListenerWrapper.reset()

        val response = buildMockResponse()
        every { delegateListener.onOpen(webSocket, response) } returns Unit
        wrapper.onOpen(webSocket, response)

        assertThat(otelTesting.logRecords).isEmpty()
        verify(exactly = 1) { delegateListener.onOpen(webSocket, response) }
    }

    @Test
    fun testInstrumentationInstallAndUninstall() {
        val instrumentation = OkHttpWebsocketInstrumentation()
        val context = io.mockk.mockk<android.content.Context>()
        val rum =
            io.mockk.mockk<io.opentelemetry.android.OpenTelemetryRum> {
                every { openTelemetry } returns otelTesting.openTelemetry
            }

        instrumentation.install(context, rum)

        val response = buildMockResponse()
        every { delegateListener.onOpen(webSocket, response) } returns Unit
        wrapper.onOpen(webSocket, response)
        assertThat(otelTesting.logRecords).hasSize(1)

        otelTesting.clearLogRecords()
        instrumentation.uninstall(context, rum)

        wrapper.onOpen(webSocket, response)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    @Test
    fun testUninstallBeforeInstallIsSafeNoop() {
        val instrumentation = OkHttpWebsocketInstrumentation()
        val context = io.mockk.mockk<android.content.Context>()
        val rum = io.mockk.mockk<io.opentelemetry.android.OpenTelemetryRum>()

        instrumentation.uninstall(context, rum)

        val response = buildMockResponse()
        every { delegateListener.onOpen(webSocket, response) } returns Unit
        wrapper.onOpen(webSocket, response)
        assertThat(otelTesting.logRecords).isEmpty()
    }

    private fun buildMockResponse(): Response =
        Response
            .Builder()
            .request(testRequest)
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .build()
}
