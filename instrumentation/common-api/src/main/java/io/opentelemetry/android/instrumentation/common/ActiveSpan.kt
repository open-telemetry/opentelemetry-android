/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.common

import io.opentelemetry.android.semconv.AppAttributes.APP_SCREEN_PREVIOUS_NAME
import io.opentelemetry.android.semconv.internal.SemconvCompat.Companion.map
import io.opentelemetry.api.trace.Span
import io.opentelemetry.context.Scope

class ActiveSpan(
    private val lastVisibleScreen: () -> String?,
) {
    private var span: Span? = null
    private var scope: Scope? = null
    private var activeThread: Thread? = null

    fun spanInProgress(): Boolean = span != null

    // it's fine to not close the scope here, will be closed in endActiveSpan()
    fun startSpan(spanCreator: () -> Span) {
        // don't start one if there's already one in progress
        if (span != null) {
            return
        }
        val created = spanCreator()
        span = created
        scope = created.makeCurrent()
        activeThread = Thread.currentThread()
        threadActiveSpans.get()?.addLast(this)
    }

    fun endActiveSpan() {
        val stack = threadActiveSpans.get()
        if (stack != null && activeThread === Thread.currentThread() && stack.contains(this)) {
            val above = ArrayDeque<ActiveSpan>()
            while (stack.isNotEmpty()) {
                val top = stack.removeLast()
                top.scope?.close()
                top.scope = null
                if (top === this) {
                    break
                }
                above.addLast(top)
            }
            span?.end()
            span = null
            activeThread = null
            while (above.isNotEmpty()) {
                val item = above.removeLast()
                item.scope = item.span?.makeCurrent()
                stack.addLast(item)
            }
            if (stack.isEmpty()) {
                threadActiveSpans.remove()
            }
            return
        }
        scope?.let {
            it.close()
            scope = null
        }
        span?.let {
            it.end()
            span = null
        }
        activeThread = null
    }

    fun addEvent(eventName: String) {
        span?.addEvent(eventName)
    }

    fun addPreviousScreenAttribute(screenName: String) {
        span?.let {
            val previouslyVisibleScreen = lastVisibleScreen()
            if (previouslyVisibleScreen != null && screenName != previouslyVisibleScreen) {
                it.setAttribute(map(APP_SCREEN_PREVIOUS_NAME), previouslyVisibleScreen)
            }
        }
    }

    private companion object {
        private val threadActiveSpans: ThreadLocal<ArrayDeque<ActiveSpan>> =
            object : ThreadLocal<ArrayDeque<ActiveSpan>>() {
                override fun initialValue(): ArrayDeque<ActiveSpan> = ArrayDeque()
            }
    }
}
