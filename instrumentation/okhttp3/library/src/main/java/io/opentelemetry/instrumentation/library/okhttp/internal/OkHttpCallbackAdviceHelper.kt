/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.library.okhttp.internal

import io.opentelemetry.context.Context
import io.opentelemetry.instrumentation.api.util.VirtualField
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.Request

/**
 * This class is internal and is hence not for public use. Its APIs are unstable and can change at
 * any time.
 */
internal object OkHttpCallbackAdviceHelper {
    // Interceptor.Chain exposes the executing call since OkHttp 3.9.
    private val supportsCall =
        try {
            Interceptor.Chain::class.java.getMethod("call")
            true
        } catch (_: NoSuchMethodException) {
            false
        }
    private val callContext = VirtualField.find(Call::class.java, Context::class.java)
    private val legacyRequestContext = VirtualField.find(Request::class.java, Context::class.java)

    @JvmStatic
    fun captureContext(call: Call): Context? {
        val context = Context.current()
        if (context == Context.root()) {
            return null
        }

        if (supportsCall) {
            callContext.set(call, context)
        } else {
            legacyRequestContext.set(call.request(), context)
        }
        return context
    }

    fun takeContext(chain: Interceptor.Chain): Context? {
        if (!supportsCall) {
            return legacyRequestContext.get(chain.request())
        }
        val call = chain.call()
        val context = callContext.get(call) ?: return null
        callContext.set(call, null)
        return context
    }
}
