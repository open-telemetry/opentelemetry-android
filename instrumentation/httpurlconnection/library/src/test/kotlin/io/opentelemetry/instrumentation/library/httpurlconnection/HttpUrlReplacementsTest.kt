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
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.Context
import io.opentelemetry.instrumentation.api.instrumenter.AttributesExtractor
import io.opentelemetry.instrumentation.library.httpurlconnection.internal.HttpUrlConnectionSingletons
import io.opentelemetry.instrumentation.library.httpurlconnection.internal.HttpUrlHttpAttributesGetter
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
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
    fun `response body reads refresh the idle timeout only when bytes are consumed`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/download")
        every { connection.requestMethod } returns "GET"
        every { connection.responseCode } returns 200
        every { connection.inputStream } returns ByteArrayInputStream(byteArrayOf(0, 1, 2, 3))

        val stream = checkNotNull(HttpUrlReplacements.replacementForInputStream(connection))
        stream.use {
            every { SystemClock.uptimeMillis() } returns 1800L
            assertThat(it.read()).isZero()
            harvestAt(2600)
            assertThat(otelTesting.spans).isEmpty()

            assertThat(it.read(ByteArray(1))).isEqualTo(1)
            harvestAt(3400)
            assertThat(otelTesting.spans).isEmpty()

            assertThat(it.read(ByteArray(2), 1, 1)).isEqualTo(1)
            harvestAt(4200)
            assertThat(otelTesting.spans).isEmpty()

            assertThat(it.read(ByteArray(0))).isZero()
            harvestAt(4500)
            assertThat(otelTesting.spans).hasSize(1)
        }
        assertThat(otelTesting.spans).hasSize(1)
    }

    @Test
    fun `idle harvester leaves a stream active if a read finishes while it gets the response code`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/error")
        every { connection.requestMethod } returns "GET"
        every { connection.errorStream } returns ByteArrayInputStream(byteArrayOf(1, 2))

        val stream = checkNotNull(HttpUrlReplacements.replacementForErrorStream(connection))
        stream.use {
            assertThat(it.read()).isEqualTo(1)
            every { connection.responseCode } answers {
                assertThat(stream.read()).isEqualTo(2)
                400
            } andThen 400

            harvestAt(3000)
            assertThat(otelTesting.spans).isEmpty()
            assertThat(it.read()).isEqualTo(-1)
            assertThat(otelTesting.spans).hasSize(1)
        }
    }

    @Test
    fun `harvester skips a blocked read even when it starts during response code lookup`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        val input = mockk<InputStream>()
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        every { connection.url } returns URL("http://localhost/download")
        every { connection.requestMethod } returns "GET"
        every { connection.inputStream } returns input
        every { input.read() } answers {
            reading.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            42
        }

        HttpUrlReplacements.replacementForHeaderFields(connection)
        val stream = checkNotNull(HttpUrlReplacements.replacementForInputStream(connection))
        val executor = Executors.newSingleThreadExecutor()
        try {
            lateinit var read: Future<Int>
            every { connection.responseCode } answers {
                read = executor.submit<Int> { stream.read() }
                check(reading.await(5, TimeUnit.SECONDS))
                200
            } andThen 200

            harvestAt(3000)
            harvestAt(5000)
            assertThat(otelTesting.spans).isEmpty()
            verify(exactly = 1) { connection.responseCode }

            resume.countDown()
            assertThat(read.get(5, TimeUnit.SECONDS)).isEqualTo(42)
            harvestAt(5500)
            assertThat(otelTesting.spans).isEmpty()
            harvestAt(6500)
            assertThat(otelTesting.spans).hasSize(1)
        } finally {
            resume.countDown()
            executor.shutdownNow()
            HttpUrlReplacements.replacementForDisconnect(connection)
        }
    }

    @Test
    fun `read failure ends the span and propagates the exception`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        val input = mockk<InputStream>()
        val failure = IOException("read failed")
        every { connection.url } returns URL("http://localhost/download")
        every { connection.requestMethod } returns "GET"
        every { connection.inputStream } returns input
        every { input.read() } throws failure

        val stream = checkNotNull(HttpUrlReplacements.replacementForInputStream(connection))
        assertThatThrownBy { stream.read() }.isSameAs(failure)
        assertThat(otelTesting.spans).hasSize(1)
        assertThat(
            otelTesting.spans
                .single()
                .status.statusCode,
        ).isEqualTo(StatusCode.ERROR)
    }

    @Test
    fun `a late stream read cannot refresh or end a replacement span`() {
        val connection = mockk<HttpURLConnection>(relaxed = true)
        every { connection.url } returns URL("http://localhost/reuse")
        every { connection.requestMethod } returns "GET"
        every { connection.responseCode } returns 200
        every { connection.inputStream } returns ByteArrayInputStream(byteArrayOf(1, 2))

        val stream = checkNotNull(HttpUrlReplacements.replacementForInputStream(connection))
        try {
            stream.use {
                assertThat(it.read()).isEqualTo(1)
                harvestAt(3000)
                assertThat(otelTesting.spans).hasSize(1)

                HttpUrlReplacements.replacementForResponseCode(connection)
                every { SystemClock.uptimeMillis() } returns 3800L
                assertThat(it.read()).isEqualTo(2)
                assertThat(it.read()).isEqualTo(-1)
            }
            assertThat(otelTesting.spans).hasSize(1)
            harvestAt(4500)
            assertThat(otelTesting.spans).hasSize(2)
        } finally {
            HttpUrlReplacements.replacementForDisconnect(connection)
        }
    }

    private fun harvestAt(uptimeMs: Long) {
        every { SystemClock.uptimeMillis() } returns uptimeMs
        HttpUrlReplacements.reportIdleConnectionsOlderThan(1000)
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
