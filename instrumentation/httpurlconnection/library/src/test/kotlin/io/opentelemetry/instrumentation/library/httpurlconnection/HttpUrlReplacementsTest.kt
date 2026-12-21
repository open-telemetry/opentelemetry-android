/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.httpurlconnection

import android.os.SystemClock
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.opentelemetry.api.common.AttributesBuilder
import io.opentelemetry.context.Context
import io.opentelemetry.instrumentation.api.instrumenter.AttributesExtractor
import io.opentelemetry.instrumentation.library.httpurlconnection.internal.HttpUrlConnectionSingletons
import io.opentelemetry.instrumentation.library.httpurlconnection.internal.HttpUrlHttpAttributesGetter
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class HttpUrlReplacementsTest {
    companion object {
        @JvmField
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    @BeforeEach
    fun setUp() {
        mockkStatic(SystemClock::class)
        every { SystemClock.uptimeMillis() } returns 1000L
        HttpUrlConnectionSingletons.configure(HttpUrlInstrumentation(), otelTesting.openTelemetry)
    }

    @AfterEach
    fun tearDown() {
        HttpUrlConnectionSingletons.reset()
        unmockkStatic(SystemClock::class)
    }

    @Test
    fun `unknown content type and encoding return null`() {
        val connection = mockk<URLConnection>()
        every { connection.contentType } returns null
        every { connection.contentEncoding } returns null

        assertThat(HttpUrlReplacements.replacementForContentType(connection)).isNull()
        assertThat(HttpUrlReplacements.replacementForContentEncoding(connection)).isNull()
    }

    @Test
    fun `replacementForContent returns null when no requested type matches`() {
        val connection = mockk<URLConnection>()
        val classes = arrayOf<Class<*>?>(String::class.java)
        every { connection.getContent(classes) } returns null

        assertThat(HttpUrlReplacements.replacementForContent(connection, classes)).isNull()
    }

    @Test
    fun `missing headers return null by name and index`() {
        val connection = mockk<URLConnection>()
        every { connection.getHeaderField("X-Missing") } returns null
        every { connection.getHeaderFieldKey(1) } returns null
        every { connection.getHeaderField(1) } returns null

        assertThat(HttpUrlReplacements.replacementForHeaderField(connection, "X-Missing")).isNull()
        assertThat(HttpUrlReplacements.replacementForHeaderFieldKey(connection, 1)).isNull()
        assertThat(HttpUrlReplacements.replacementForHeaderField(connection, 1)).isNull()
    }

    @Test
    fun `HTTP header iteration preserves values and returns null past the last header`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/test")
        every { connection.requestMethod } returns "GET"
        every { connection.responseCode } returns 200
        every { connection.getHeaderFieldKey(1) } returns "Content-Type"
        every { connection.getHeaderField(1) } returns "text/plain"
        every { connection.getHeaderFieldKey(2) } returns null
        every { connection.getHeaderField(2) } returns null

        try {
            assertThat(HttpUrlReplacements.replacementForHttpHeaderFieldKey(connection, 1)).isEqualTo("Content-Type")
            assertThat(HttpUrlReplacements.replacementForHttpHeaderField(connection, 1)).isEqualTo("text/plain")
            assertThat(HttpUrlReplacements.replacementForHttpHeaderFieldKey(connection, 2)).isNull()
            assertThat(HttpUrlReplacements.replacementForHttpHeaderField(connection, 2)).isNull()
        } finally {
            HttpUrlReplacements.replacementForDisconnect(connection)
        }
    }

    @Test
    fun `replacementForResponseMessage preserves a null HTTP response message`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/test")
        every { connection.requestMethod } returns "GET"
        every { connection.responseCode } returns 200
        every { connection.responseMessage } returns null

        try {
            assertThat(HttpUrlReplacements.replacementForResponseMessage(connection)).isNull()
        } finally {
            HttpUrlReplacements.replacementForDisconnect(connection)
        }
    }

    @Test
    fun `replacementForInputStream returns stream directly and closes safely for non-HttpURLConnection`() {
        val connection = mockk<URLConnection>(relaxed = true)
        val bytes = "hello".toByteArray()
        val inputStream = ByteArrayInputStream(bytes)
        every { connection.getInputStream() } returns inputStream

        val resultStream: InputStream? = HttpUrlReplacements.replacementForInputStream(connection)

        assertThat(resultStream).isNotNull
        assertThat(resultStream?.readBytes()).isEqualTo(bytes)
        assertThatCode { resultStream?.close() }.doesNotThrowAnyException()
        verify(exactly = 0) { connection.setRequestProperty(any(), any()) }
        assertThat(otelTesting.spans).isEmpty()
    }

    @Test
    fun `replacementForResponseCode returns unknown for non-HttpURLConnection`() {
        val connection = mockk<URLConnection>(relaxed = true)

        val code = HttpUrlReplacements.replacementForResponseCode(connection)

        assertThat(code).isEqualTo(-1)
        verify(exactly = 0) { connection.setRequestProperty(any(), any()) }
        assertThat(otelTesting.spans).isEmpty()
    }

    @Test
    fun `replacementForResponseMessage returns empty string for non-HttpURLConnection`() {
        val connection = mockk<URLConnection>(relaxed = true)

        val message = HttpUrlReplacements.replacementForResponseMessage(connection)

        assertThat(message).isEmpty()
        verify(exactly = 0) { connection.setRequestProperty(any(), any()) }
        assertThat(otelTesting.spans).isEmpty()
    }

    @Test
    fun `replacementForConnect does not fail for non-HttpURLConnection`() {
        val connection = mockk<URLConnection>(relaxed = true)

        assertThatCode { HttpUrlReplacements.replacementForConnect(connection) }.doesNotThrowAnyException()
        verify { connection.connect() }
        verify(exactly = 0) { connection.setRequestProperty(any(), any()) }
        assertThat(otelTesting.spans).isEmpty()
    }

    @Test
    fun `replacementForOutputStream does not fail for non-HttpURLConnection`() {
        val connection = mockk<URLConnection>(relaxed = true)
        val outputStream = ByteArrayOutputStream()
        every { connection.getOutputStream() } returns outputStream

        val result = HttpUrlReplacements.replacementForOutputStream(connection)

        assertThat(result).isSameAs(outputStream)
        verify(exactly = 0) { connection.setRequestProperty(any(), any()) }
        assertThat(otelTesting.spans).isEmpty()
    }

    @Test
    fun `reportIdleConnectionsOlderThan safely ignores non-HttpURLConnection`() {
        assertThatCode {
            HttpUrlReplacements.reportIdleConnectionsOlderThan(0)
        }.doesNotThrowAnyException()
    }

    @Test
    fun `HttpUrlHttpAttributesGetter returns null request method for non-HttpURLConnection`() {
        val getter = HttpUrlHttpAttributesGetter()
        val connection = mockk<URLConnection>()

        assertThat(getter.getHttpRequestMethod(connection)).isNull()
    }

    @Test
    fun `HttpURLConnection control confirms tracing is active and records span`() {
        val httpConnection = mockk<HttpURLConnection>(relaxed = true)
        every { httpConnection.url } returns URL("http://localhost/test")
        every { httpConnection.requestMethod } returns "GET"
        every { httpConnection.responseCode } returns 200
        val httpStream = ByteArrayInputStream("http response".toByteArray())
        every { httpConnection.getInputStream() } returns httpStream

        val httpResultStream = HttpUrlReplacements.replacementForInputStream(httpConnection)
        verify { httpConnection.setRequestProperty("traceparent", any()) }

        httpResultStream?.close()
        assertThat(otelTesting.spans).hasSize(1)
        assertThat(otelTesting.spans[0].name).isEqualTo("GET")
    }

    @Test
    fun `concurrent disconnect and harvester end span only once`() {
        val onEndCalls = AtomicInteger(0)
        val firstEndEntered = CountDownLatch(1)
        val allowFirstEndToFinish = CountDownLatch(1)

        val instrumentation =
            HttpUrlInstrumentation().apply {
                addAttributesExtractor(
                    object : AttributesExtractor<URLConnection, Int?> {
                        override fun onStart(
                            attributes: AttributesBuilder,
                            parentContext: Context,
                            connection: URLConnection,
                        ) {
                        }

                        override fun onEnd(
                            attributes: AttributesBuilder,
                            context: Context,
                            connection: URLConnection,
                            responseCode: Int?,
                            error: Throwable?,
                        ) {
                            if (onEndCalls.incrementAndGet() == 1) {
                                firstEndEntered.countDown()
                                allowFirstEndToFinish.await(5, TimeUnit.SECONDS)
                            }
                        }
                    },
                )
            }
        HttpUrlConnectionSingletons.configure(instrumentation, otelTesting.openTelemetry)

        val httpConnection = mockk<HttpURLConnection>(relaxed = true)
        every { httpConnection.url } returns URL("http://localhost/race")
        every { httpConnection.requestMethod } returns "GET"
        every { httpConnection.responseCode } returns 200

        // Marks connection harvestable with lastSeenTime = 1000L.
        HttpUrlReplacements.replacementForResponseCode(httpConnection)
        every { SystemClock.uptimeMillis() } returns 5000L

        val executor = Executors.newFixedThreadPool(2)
        try {
            val disconnectFuture =
                executor.submit {
                    HttpUrlReplacements.replacementForDisconnect(httpConnection)
                }

            assertThat(firstEndEntered.await(5, TimeUnit.SECONDS)).isTrue()

            val harvesterFuture =
                executor.submit {
                    HttpUrlReplacements.reportIdleConnectionsOlderThan(0)
                }
            harvesterFuture.get(5, TimeUnit.SECONDS)

            allowFirstEndToFinish.countDown()
            disconnectFuture.get(5, TimeUnit.SECONDS)

            assertThat(onEndCalls.get()).isEqualTo(1)
            assertThat(otelTesting.spans).hasSize(1)
        } finally {
            allowFirstEndToFinish.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `idle harvester does not end a replacement span`() {
        val harvesterReadingResponse = CountDownLatch(1)
        val allowHarvesterToContinue = CountDownLatch(1)
        val responseReads = AtomicInteger()
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/harvest")
        every { connection.requestMethod } returns "GET"
        every { connection.inputStream } returns ByteArrayInputStream(byteArrayOf())
        every { connection.getHeaderField("X-Test") } returns "value"
        every { connection.responseCode } returns 200

        val stream = checkNotNull(HttpUrlReplacements.replacementForInputStream(connection))
        HttpUrlReplacements.replacementForResponseCode(connection)
        every { SystemClock.uptimeMillis() } returns 5000L
        every { connection.responseCode } answers {
            if (responseReads.getAndIncrement() == 0) {
                harvesterReadingResponse.countDown()
                check(allowHarvesterToContinue.await(5, TimeUnit.SECONDS))
            }
            200
        }

        val executor = Executors.newSingleThreadExecutor()
        try {
            val harvest = executor.submit { HttpUrlReplacements.reportIdleConnectionsOlderThan(0) }
            assertThat(harvesterReadingResponse.await(5, TimeUnit.SECONDS)).isTrue()

            stream.close()
            HttpUrlReplacements.replacementForHeaderField(connection, "X-Test")

            allowHarvesterToContinue.countDown()
            harvest.get(5, TimeUnit.SECONDS)
            assertThat(otelTesting.spans).hasSize(1)

            HttpUrlReplacements.replacementForDisconnect(connection)
            assertThat(otelTesting.spans).hasSize(2)
        } finally {
            allowHarvesterToContinue.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `reentrant header read during onEnd does not start a second span`() {
        val instrumentation =
            HttpUrlInstrumentation().apply {
                addAttributesExtractor(
                    object : AttributesExtractor<URLConnection, Int?> {
                        override fun onStart(
                            attributes: AttributesBuilder,
                            parentContext: Context,
                            connection: URLConnection,
                        ) {
                        }

                        override fun onEnd(
                            attributes: AttributesBuilder,
                            context: Context,
                            connection: URLConnection,
                            responseCode: Int?,
                            error: Throwable?,
                        ) {
                            HttpUrlReplacements.replacementForHeaderField(connection, "X-Test")
                        }
                    },
                )
            }
        HttpUrlConnectionSingletons.configure(instrumentation, otelTesting.openTelemetry)

        val httpConnection = mockk<HttpURLConnection>(relaxed = true)
        every { httpConnection.url } returns URL("http://localhost/reentrant")
        every { httpConnection.requestMethod } returns "GET"
        every { httpConnection.responseCode } returns 200
        every { httpConnection.getHeaderField("X-Test") } returns "value"

        HttpUrlReplacements.replacementForConnect(httpConnection)
        HttpUrlReplacements.replacementForDisconnect(httpConnection)
        every { SystemClock.uptimeMillis() } returns 1001L
        HttpUrlReplacements.reportIdleConnectionsOlderThan(0)

        assertThat(otelTesting.spans).hasSize(1)
    }
}
