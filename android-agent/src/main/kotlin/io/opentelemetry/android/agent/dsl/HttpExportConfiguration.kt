/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.connectivity.ClientTlsConnectivity
import io.opentelemetry.android.agent.connectivity.Compression
import io.opentelemetry.android.agent.connectivity.HttpEndpointConnectivity
import io.opentelemetry.android.agent.connectivity.SSLContextConnectivity
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Type-safe config DSL that controls how HTTP export of telemetry should behave.
 */
@OpenTelemetryDslMarker
class HttpExportConfiguration internal constructor() {
    /**
     * Global URL for HTTP export requests.
     */
    var baseUrl: String = ""

    /**
     * Static global headers that should be attached to any HTTP export requests. These override
     * signal-specific [EndpointConfiguration.headers]; [headerSupplier] values override both.
     */
    var baseHeaders: Map<String, String> = emptyMap()

    private var headersSupplier: () -> Map<String, String> = { emptyMap() }

    /**
     * Supplies additional global headers for each HTTP export request across all signals. Supplied
     * values override [baseHeaders] and signal-specific headers with the same key. The supplier
     * runs on exporter threads and must be thread-safe and non-blocking. Use it to read a cached
     * authentication token rather than refreshing the token here.
     */
    fun headerSupplier(supplier: () -> Map<String, String>) {
        headersSupplier = supplier
    }

    /**
     * Default compression algorithm for all export requests.
     */
    var compression: Compression = Compression.GZIP

    private var sslContextConnectivity: SSLContextConnectivity? = null

    @OptIn(Incubating::class)
    private var clientTlsConnectivity: ClientTlsConnectivity? = null

    /**
     * Default SSL context for all export requests. Cannot be combined with [clientTls].
     */
    @Deprecated("Use the sslContext(sslContext, trustManager) function instead.")
    var sslContext: SSLContextConnectivity?
        get() = sslContextConnectivity

        @Deprecated(
            "Use the sslContext(sslContext, trustManager) function instead.",
            ReplaceWith("sslContext(value.sslContext, value.sslX509TrustManager)"),
        )
        set(value) {
            sslContextConnectivity = value
        }

    /**
     * Sets the default SSL context and trust manager for all export requests.
     */
    @Incubating
    fun sslContext(
        sslContext: SSLContext,
        trustManager: X509TrustManager,
    ) {
        sslContextConnectivity = SSLContextConnectivity(sslContext, trustManager)
    }

    /**
     * Sets the client key and the certificate chain to use for verifying client
     * for all requests when TLS is enabled.
     *
     * @param privateKeyPem client key PKCS8 in PEM format.
     * @param certificatePem client certificate chain in PEM format.
     */
    @Incubating
    fun clientTls(
        privateKeyPem: ByteArray,
        certificatePem: ByteArray,
    ) {
        clientTlsConnectivity = ClientTlsConnectivity(privateKeyPem, certificatePem)
    }

    /**
     * Sets ths client key and the certificate chain to use for verifying client
     * for all requests when TLS is enabled. Cannot be combined with [sslContext].
     */
    @Incubating
    @Deprecated("Use the clientTls(privateKeyPem, certificatePem) function instead.")
    var clientTls: ClientTlsConnectivity?
        get() = clientTlsConnectivity

        @Deprecated(
            "Use the clientTls(privateKeyPem, certificatePem) function instead.",
            ReplaceWith("clientTls(value.privateKeyPem, value.certificatePem)"),
        )
        set(value) {
            clientTlsConnectivity = value
        }

    private val spansConfig: EndpointConfiguration = EndpointConfiguration("")
    private val logsConfig: EndpointConfiguration = EndpointConfiguration("")
    private val metricsConfig: EndpointConfiguration = EndpointConfiguration("")

    @OptIn(Incubating::class)
    internal fun validate() {
        require(sslContextConnectivity == null || clientTlsConnectivity == null) {
            "sslContext and clientTls cannot be combined"
        }
    }

    internal fun spansEndpointUrl(): String = chooseUrlSource(spansConfig)

    internal fun logsEndpointUrl(): String = chooseUrlSource(logsConfig)

    internal fun metricsEndpointUrl(): String = chooseUrlSource(metricsConfig)

    internal fun spansEndpoint(): HttpEndpointConnectivity =
        @OptIn(Incubating::class)
        HttpEndpointConnectivity.forTraces(
            chooseUrlSource(spansConfig),
            isFullUrl(spansConfig),
            resolveEndpointHeaders(spansConfig),
            chooseCompression(spansConfig.compression),
            sslContextConnectivity,
            clientTlsConnectivity,
        )

    internal fun logsEndpoint(): HttpEndpointConnectivity =
        @OptIn(Incubating::class)
        HttpEndpointConnectivity.forLogs(
            chooseUrlSource(logsConfig),
            isFullUrl(logsConfig),
            resolveEndpointHeaders(logsConfig),
            chooseCompression(logsConfig.compression),
            sslContextConnectivity,
            clientTlsConnectivity,
        )

    internal fun metricsEndpoint(): HttpEndpointConnectivity =
        @OptIn(Incubating::class)
        HttpEndpointConnectivity.forMetrics(
            chooseUrlSource(metricsConfig),
            isFullUrl(metricsConfig),
            resolveEndpointHeaders(metricsConfig),
            chooseCompression(metricsConfig.compression),
            sslContextConnectivity,
            clientTlsConnectivity,
        )

    private fun resolveEndpointHeaders(cfg: EndpointConfiguration): () -> Map<String, String> =
        {
            cfg.headers + baseHeaders + headersSupplier()
        }

    private fun chooseUrlSource(cfg: EndpointConfiguration): String =
        cfg.fullUrl?.takeUnless { it.isBlank() } ?: cfg.url.ifBlank { baseUrl }

    private fun isFullUrl(cfg: EndpointConfiguration): Boolean = !cfg.fullUrl.isNullOrBlank()

    private fun chooseCompression(signalConfigCompression: Compression?): Compression = signalConfigCompression ?: this.compression

    /**
     * Override the default configuration for the v1/traces endpoint only.
     */
    fun spans(action: EndpointConfiguration.() -> Unit) {
        spansConfig.action()
    }

    /**
     * Override the default configuration for the v1/logs endpoint only.
     */
    fun logs(action: EndpointConfiguration.() -> Unit) {
        logsConfig.action()
    }

    /**
     * Override the default configuration for the v1/metrics endpoint only.
     */
    fun metrics(action: EndpointConfiguration.() -> Unit) {
        metricsConfig.action()
    }
}
