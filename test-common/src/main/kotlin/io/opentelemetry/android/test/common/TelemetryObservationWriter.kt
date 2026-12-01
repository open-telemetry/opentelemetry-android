/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.trace.data.SpanData
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale

internal object TelemetryObservationWriter {
    fun write(
        outputDirectory: File,
        spans: List<SpanData>,
        logs: List<LogRecordData>,
    ) {
        val signals =
            spans.map {
                signal("span", it.name, it.instrumentationScopeInfo.name, it.attributes, it.kind.name.lowercase(Locale.ROOT))
            } +
                logs.map {
                    signal(
                        if (it.eventName ==
                            null
                        ) {
                            "log"
                        } else {
                            "event"
                        },
                        it.eventName.orEmpty(),
                        it.instrumentationScopeInfo.name,
                        it.attributes,
                    )
                }
        val observation = buildJsonObject { put("signals", JsonArray(signals)) }
        outputDirectory.mkdirs()
        File.createTempFile("observation-", ".telemetry.json", outputDirectory).writeText(observation.toString())
    }

    private fun signal(
        type: String,
        name: String,
        scope: String,
        attributes: Attributes,
        spanKind: String? = null,
    ): JsonObject =
        buildJsonObject {
            put("type", type)
            put("name", name)
            put("scope", scope)
            spanKind?.let { put("span_kind", it) }
            put(
                "attributes",
                JsonArray(
                    attributes.asMap().keys.sortedBy { it.key }.map { key ->
                        buildJsonObject {
                            put("name", key.key)
                            put(
                                "type",
                                key.type.name
                                    .lowercase(Locale.ROOT)
                                    .replace("long", "int")
                                    .replace("_array", "[]"),
                            )
                        }
                    },
                ),
            )
        }
}
