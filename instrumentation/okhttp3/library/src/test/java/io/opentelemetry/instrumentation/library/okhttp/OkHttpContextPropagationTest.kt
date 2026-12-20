/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.okhttp

import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.library.okhttp.internal.OkHttpCallbackAdviceHelper
import io.opentelemetry.instrumentation.library.okhttp.internal.OkHttpSingletons
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class OkHttpContextPropagationTest {
    private val client = OkHttpClient()
    private val request = Request.Builder().url("https://example.com/").build()
    private val key = ContextKey.named<String>("operation")

    @Test
    fun queuedCallsSharingARequestKeepTheirOwnContexts() {
        val first = client.newCall(request)
        val second = client.newCall(request)
        val a = Context.current().with(key, "a")
        val b = Context.current().with(key, "b")

        a.makeCurrent().use { OkHttpCallbackAdviceHelper.propagateContext(first) }
        b.makeCurrent().use { OkHttpCallbackAdviceHelper.propagateContext(second) }

        assertContextDuringCall(first, a)
        assertContextDuringCall(second, b)
    }

    @Test
    fun clonedCallDoesNotInheritTheOriginalContext() {
        val original = client.newCall(request)
        val parent = Context.current().with(key, "original")
        parent.makeCurrent().use { OkHttpCallbackAdviceHelper.propagateContext(original) }

        assertContextDuringCall(original.clone(), Context.current())
        assertContextDuringCall(original, parent)
    }

    private fun assertContextDuringCall(
        call: Call,
        expected: Context,
    ) {
        val previous = Context.current()
        val chain = mockk<Interceptor.Chain>()
        every { chain.call() } returns call
        every { chain.request() } returns call.request()
        every { chain.proceed(call.request()) } answers {
            assertThat(Context.current()).isSameAs(expected)
            mockk<Response>()
        }

        OkHttpSingletons.CALLBACK_CONTEXT_INTERCEPTOR.intercept(chain)

        assertThat(Context.current()).isSameAs(previous)
    }
}
