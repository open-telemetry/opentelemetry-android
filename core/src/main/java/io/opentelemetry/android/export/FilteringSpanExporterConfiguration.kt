/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.export

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.contrib.interceptor.InterceptableSpanExporter
import io.opentelemetry.contrib.interceptor.api.Interceptor
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SpanExporter

/** Configures which spans [FilteringSpanExporter.with] drops before export. */
class FilteringSpanExporterConfiguration internal constructor(
    private val delegate: SpanExporter,
) {
    private var predicate: (SpanData) -> Boolean = { false }

    /** Rejects spans whose name exactly matches [name], with case sensitivity. */
    fun rejectSpansNamed(name: String) {
        rejecting { it.name == name }
    }

    /** Rejects spans whose name matches [spanNamePredicate]. */
    fun rejectSpansNamed(spanNamePredicate: (String) -> Boolean) {
        rejecting { spanNamePredicate(it.name) }
    }

    /** Rejects spans whose name contains [substring], with case sensitivity. */
    fun rejectSpansWithNameContaining(substring: String) {
        rejecting { it.name.contains(substring) }
    }

    /** Rejects spans for which [predicate] returns true. */
    fun rejecting(predicate: (SpanData) -> Boolean) {
        val previous = this.predicate
        this.predicate = { span -> previous(span) || predicate(span) }
    }

    /** Rejects spans when any listed attribute is present and its predicate returns true. */
    @Suppress("UNCHECKED_CAST")
    fun rejectSpansWithMatchingAttributes(attrRejection: MutableMap<AttributeKey<*>, Function1<*, Boolean>>) {
        rejectMatchingAttributes(attrRejection) { match, value -> (match as (Any) -> Boolean)(value) }
    }

    internal fun <P> rejectMatchingAttributes(
        attrRejection: Map<AttributeKey<*>, P>,
        matches: (P, Any) -> Boolean,
    ) {
        if (attrRejection.isEmpty()) {
            return
        }
        rejecting { span ->
            val attributes = span.attributes
            attrRejection.any { (key, valuePredicate) ->
                val value = attributes.get(key)
                value != null && matches(valuePredicate, value)
            }
        }
    }

    internal fun build(): SpanExporter = InterceptableSpanExporter(delegate, Interceptor<SpanData> { it.takeUnless(predicate) })
}
