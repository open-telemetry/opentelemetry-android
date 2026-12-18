/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.okhttp.websocket.internal

import io.opentelemetry.android.semconv.WebsocketAttributes.WebsocketMessageTypeValues
import io.opentelemetry.android.semconv.events.WebsocketCloseEvent
import io.opentelemetry.android.semconv.events.WebsocketErrorEvent
import io.opentelemetry.android.semconv.events.WebsocketMessageEvent
import io.opentelemetry.android.semconv.events.WebsocketOpenEvent
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.semconv.HttpAttributes
import io.opentelemetry.kotlin.semconv.NetworkAttributes
import io.opentelemetry.kotlin.semconv.ServerAttributes
import io.opentelemetry.kotlin.semconv.UrlAttributes
import io.opentelemetry.kotlin.toOtelKotlinApi
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

class WebsocketListenerWrapper(
    private val delegate: WebSocketListener,
) : WebSocketListener() {
    override fun onClosing(
        webSocket: WebSocket,
        code: Int,
        reason: String,
    ) {
        delegate.onClosing(webSocket, code, reason)
    }

    override fun onClosed(
        webSocket: WebSocket,
        code: Int,
        reason: String,
    ) {
        val request = webSocket.request()
        WebsocketCloseEvent().emit(logger) {
            setWebsocketAttributes(request)
        }
        delegate.onClosed(webSocket, code, reason)
    }

    override fun onOpen(
        webSocket: WebSocket,
        response: Response,
    ) {
        val request = webSocket.request()
        WebsocketOpenEvent().emit(logger) {
            setWebsocketAttributes(request)
        }
        delegate.onOpen(webSocket, response)
    }

    override fun onMessage(
        webSocket: WebSocket,
        text: String,
    ) {
        val request = webSocket.request()
        WebsocketMessageEvent(
            websocketMessageSize = text.utf8ByteCount(),
            websocketMessageType = WebsocketMessageTypeValues.TEXT.value,
        ).emit(logger) {
            setWebsocketAttributes(request)
        }
        delegate.onMessage(webSocket, text)
    }

    override fun onMessage(
        webSocket: WebSocket,
        bytes: ByteString,
    ) {
        val request = webSocket.request()
        WebsocketMessageEvent(
            websocketMessageSize = bytes.size.toLong(),
            websocketMessageType = WebsocketMessageTypeValues.BYTES.value,
        ).emit(logger) {
            setWebsocketAttributes(request)
        }
        delegate.onMessage(webSocket, bytes)
    }

    override fun onFailure(
        webSocket: WebSocket,
        t: Throwable,
        response: Response?,
    ) {
        val request = webSocket.request()
        WebsocketErrorEvent().emit(logger) {
            setWebsocketAttributes(request)
        }
        delegate.onFailure(webSocket, t, response)
    }

    private fun String.utf8ByteCount(): Long {
        var byteCount = 0L
        var index = 0
        while (index < length) {
            val codePoint = Character.codePointAt(this, index)
            byteCount +=
                when {
                    codePoint < 0x80 -> 1

                    codePoint < 0x800 -> 2

                    // The UTF-8 encoder replaces an unpaired surrogate with a single '?' byte.
                    codePoint in 0xD800..0xDFFF -> 1

                    codePoint < 0x10000 -> 3

                    else -> 4
                }
            index += Character.charCount(codePoint)
        }
        return byteCount
    }

    private fun AttributesMutator.setWebsocketAttributes(request: Request) {
        setStringAttribute(NetworkAttributes.NETWORK_PROTOCOL_NAME, "websocket")
        setStringAttribute(HttpAttributes.HTTP_REQUEST_METHOD, request.method)
        setStringAttribute(UrlAttributes.URL_FULL, request.url.toString())
        setStringAttribute(ServerAttributes.SERVER_ADDRESS, request.url.host)
        setLongAttribute(NetworkAttributes.NETWORK_PEER_PORT, request.url.port.toLong())
    }

    companion object {
        private const val SCOPE = "io.opentelemetry.websocket.events"

        private val noopLogger: Logger =
            NoopOpenTelemetry.loggerProvider.getLogger(SCOPE)

        @Volatile
        private var logger: Logger = noopLogger

        @JvmStatic
        fun configure(openTelemetry: OpenTelemetry) {
            logger =
                openTelemetry
                    .toOtelKotlinApi()
                    .loggerProvider
                    .getLogger(SCOPE)
        }

        @JvmStatic
        fun reset() {
            logger = noopLogger
        }
    }
}
