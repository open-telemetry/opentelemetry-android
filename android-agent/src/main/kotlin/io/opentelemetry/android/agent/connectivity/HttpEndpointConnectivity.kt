/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.connectivity

import io.opentelemetry.android.Incubating

internal class HttpEndpointConnectivity private constructor(
    private val url: String,
    private val headers: () -> Map<String, String>,
    private val compression: Compression,
    private val sslContext: SSLContextConnectivity?,
    @OptIn(Incubating::class)
    private val clientTls: ClientTlsConnectivity? = null,
) : EndpointConnectivity {
    companion object {
        fun forTraces(
            baseUrl: String,
            fullUrl: Boolean = false,
            headers: () -> Map<String, String>,
            compression: Compression,
            sslContext: SSLContextConnectivity?,
            @OptIn(Incubating::class)
            clientTls: ClientTlsConnectivity?,
        ): HttpEndpointConnectivity =
            @OptIn(Incubating::class)
            HttpEndpointConnectivity(
                signalUrl(baseUrl, fullUrl, "/v1/traces"),
                headers,
                compression,
                sslContext,
                clientTls,
            )

        fun forLogs(
            baseUrl: String,
            fullUrl: Boolean = false,
            headers: () -> Map<String, String>,
            compression: Compression,
            sslContext: SSLContextConnectivity?,
            @OptIn(Incubating::class)
            clientTls: ClientTlsConnectivity?,
        ): HttpEndpointConnectivity =
            @OptIn(Incubating::class)
            HttpEndpointConnectivity(
                signalUrl(baseUrl, fullUrl, "/v1/logs"),
                headers,
                compression,
                sslContext,
                clientTls,
            )

        fun forMetrics(
            baseUrl: String,
            fullUrl: Boolean = false,
            headers: () -> Map<String, String>,
            compression: Compression,
            sslContext: SSLContextConnectivity?,
            @OptIn(Incubating::class)
            clientTls: ClientTlsConnectivity?,
        ): HttpEndpointConnectivity =
            @OptIn(Incubating::class)
            HttpEndpointConnectivity(
                signalUrl(baseUrl, fullUrl, "/v1/metrics"),
                headers,
                compression,
                sslContext,
                clientTls,
            )

        private fun signalUrl(
            baseUrl: String,
            fullUrl: Boolean,
            path: String,
        ): String {
            if (fullUrl) return baseUrl
            val prefix = baseUrl.takeWhile { it != '?' && it != '#' }
            return prefix.trimEnd('/') + path + baseUrl.substring(prefix.length)
        }
    }

    override fun getUrl(): String = url

    override fun getHeaders(): Map<String, String> = headers()

    override fun getCompression(): Compression = compression

    override fun getSslContext(): SSLContextConnectivity? = sslContext

    @OptIn(Incubating::class)
    override fun getClientTls(): ClientTlsConnectivity? = clientTls
}
