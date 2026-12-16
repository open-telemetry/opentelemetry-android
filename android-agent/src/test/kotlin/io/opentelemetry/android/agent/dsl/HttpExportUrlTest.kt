/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class HttpExportUrlTest {
    @Test
    fun `signal paths precede the query and fragment`() {
        val config =
            HttpExportConfiguration().apply {
                baseUrl = "https://collector.example/otlp/?tenant=a%2Fb&region=us#test"
                logs { url = "https://collector.example?tenant=logs/" }
                metrics { url = "https://collector.example/otlp#test" }
            }

        assertThat(config.spansEndpoint().getUrl()).isEqualTo("https://collector.example/otlp/v1/traces?tenant=a%2Fb&region=us#test")
        assertThat(config.logsEndpoint().getUrl()).isEqualTo("https://collector.example/v1/logs?tenant=logs/")
        assertThat(config.metricsEndpoint().getUrl()).isEqualTo("https://collector.example/otlp/v1/metrics#test")
    }

    @Test
    fun `full URL with a query is used as is`() {
        val endpoint = "https://collector.example/custom?tenant=a%2Fb"
        val config = HttpExportConfiguration().apply { spans { fullUrl = endpoint } }

        assertThat(config.spansEndpoint().getUrl()).isEqualTo(endpoint)
    }
}
