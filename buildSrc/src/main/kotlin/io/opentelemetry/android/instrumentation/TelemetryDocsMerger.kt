/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.gradle.api.logging.Logging
import java.io.File

internal object TelemetryDocsMerger {
    private val logger = Logging.getLogger(TelemetryDocsMerger::class.java)

    fun merge(
        moduleName: String,
        scopeNames: List<String>,
        observationFiles: Set<File>,
        resolvedRegistryFile: File,
        outputFile: File,
    ) {
        require(scopeNames.isNotEmpty()) {
            "telemetryDocs.scopeNames must declare at least one instrumentation scope for $moduleName."
        }
        val observations =
            observationFiles
                .sortedBy(File::getAbsolutePath)
                .flatMap(::readObservations)
                .filter { it.scope in scopeNames }
        if (observations.isEmpty()) {
            throw GradleException("No telemetry observations matched $moduleName scopes ${scopeNames.sorted()}.")
        }
        val registry = readRegistry(resolvedRegistryFile)
        val provenance = mutableMapOf<String, String>()
        registry.flatMap { it.attributes }.forEach { attribute ->
            provenance.merge(attribute.name, attribute.provenance) { current, candidate ->
                if (current == "local" || candidate == "local") "local" else "upstream"
            }
        }
        val merged =
            observations
                .map { it to findGroup(moduleName, it, registry) }
                .groupBy { (signal, group) ->
                    SignalKey(
                        signal.type,
                        signal.name.takeUnless { signal.type == "span" },
                        signal.scope,
                        signal.spanKind,
                        group?.id ?: "unidentified",
                    )
                }.map { (key, classified) ->
                    val group = classified.first().second
                    val attributes =
                        classified
                            .flatMap { it.first.attributes }
                            .groupBy { it.name }
                            .map { (name, values) ->
                                val types = values.map { it.type }.distinct().sorted()
                                if (types.size != 1) {
                                    throw GradleException(
                                        "$moduleName observed conflicting types for $key attribute $name: ${types.joinToString()}",
                                    )
                                }
                                Attribute(
                                    name,
                                    types.single(),
                                    group?.attributes?.find { it.name == name }?.provenance
                                        ?: provenance[name] ?: "none",
                                )
                            }.sortedBy { it.name }
                    if (group?.local == true) {
                        val missing = group.attributes.filter { it.required && it.name !in attributes.map { it.name } }
                        if (missing.isNotEmpty()) {
                            throw GradleException(
                                "$moduleName telemetry coverage is incomplete for $key. " +
                                    "Missing required attributes: ${missing.map { it.name }.sorted().joinToString()}.",
                            )
                        }
                    }
                    key to attributes
                }.sortedWith(
                    compareBy(
                        { it.first.type },
                        { it.first.registryId },
                        { it.first.name },
                        { it.first.scope },
                        { it.first.spanKind },
                    ),
                )
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(renderYaml(moduleName, merged))
    }

    private fun findGroup(
        module: String,
        signal: Signal,
        groups: List<Group>,
    ): Group? {
        if (signal.type != "span") return groups.firstOrNull { it.type == signal.type && it.name == signal.name }
        val observed = signal.attributes.map { it.name }.toSet()
        val candidates =
            groups
                .filter { it.type == "span" && it.spanKind == signal.spanKind }
                .filter { group -> group.attributes.filter { it.required }.all { it.name in observed } }
                .map { group -> group to group.attributes.count { it.name in observed } }
                .filter { it.second > 0 }
        val highest = candidates.maxOfOrNull { it.second }
        val best = candidates.filter { it.second == highest }.map { it.first }
        if (best.size == 1) return best.single()
        logger.warn(
            "$module span '${signal.name}' with kind '${signal.spanKind}' and scope '${signal.scope}' " +
                "matched ${best.size} semantic convention groups ${best.map { it.id }.sorted()}; using 'unidentified'.",
        )
        return null
    }

    private fun readObservations(file: File): List<Signal> {
        val root = JsonSlurper().parse(file) as Map<*, *>
        return (root["signals"] as List<*>).map { value ->
            val signal = value as Map<*, *>
            val type = signal.requiredString("type", file)
            Signal(
                type,
                signal.requiredString("name", file),
                signal.requiredString("scope", file),
                if (type == "span") signal.requiredString("span_kind", file) else null,
                (signal["attributes"] as List<*>).map { item ->
                    val attribute = item as Map<*, *>
                    Attribute(attribute.requiredString("name", file), attribute.requiredString("type", file))
                },
            )
        }
    }

    private fun readRegistry(file: File): List<Group> {
        val root = JsonSlurper().parse(file) as Map<*, *>
        val groups = (root["groups"] as List<*>).map { it as Map<*, *> }
        val localGroupIds =
            groups
                .filter { group ->
                    val lineage = group["lineage"] as? Map<*, *>
                    val provenance = lineage?.get("provenance") as? Map<*, *>
                    (provenance?.get("schema_url") as? String)
                        ?.startsWith("https://opentelemetry.io/schemas/opentelemetry-android/") == true
                }.map { it.requiredString("id", file) }
                .toSet()
        return groups.map { group ->
            val lineage = group["lineage"] as? Map<*, *>
            val attributeLineage = lineage?.get("attributes") as? Map<*, *>
            val id = group.requiredString("id", file)
            val local = id in localGroupIds
            Group(
                id,
                group.requiredString("type", file),
                group["name"] as? String,
                group["span_kind"] as? String,
                local,
                (group["attributes"] as? List<*>).orEmpty().map { item ->
                    val attribute = item as Map<*, *>
                    val name = attribute.requiredString("name", file)
                    val source = attributeLineage?.get(name) as? Map<*, *>
                    val localAttribute = (source?.get("source_group") as? String)?.let { it in localGroupIds } ?: local
                    RegistryAttribute(
                        name,
                        attribute["requirement_level"] == "required",
                        if (localAttribute) {
                            "local"
                        } else {
                            "upstream"
                        },
                    )
                },
            )
        }
    }

    private fun renderYaml(
        module: String,
        signals: List<Pair<SignalKey, List<Attribute>>>,
    ): String =
        buildString {
            appendLine("# GENERATED FILE - do not edit. Regenerated by :mergeAllTelemetryDocs.")
            appendLine("schema_version: 1")
            appendLine("module: ${JsonOutput.toJson(module)}")
            appendLine("signals:")
            signals.forEach { (key, attributes) ->
                appendLine("  - type: ${key.type}")
                key.name?.let { appendLine("    name: ${JsonOutput.toJson(it)}") }
                key.spanKind?.let { appendLine("    span_kind: ${JsonOutput.toJson(it)}") }
                appendLine("    scope: ${JsonOutput.toJson(key.scope)}")
                appendLine("    registry_id: ${JsonOutput.toJson(key.registryId)}")
                appendLine(if (attributes.isEmpty()) "    attributes: []" else "    attributes:")
                attributes.forEach { attribute ->
                    appendLine("      - name: ${JsonOutput.toJson(attribute.name)}")
                    appendLine("        type: ${attribute.type}")
                    appendLine("        registry: ${attribute.provenance}")
                }
            }
        }

    private fun Map<*, *>.requiredString(
        key: String,
        file: File,
    ): String = this[key] as? String ?: throw GradleException("Missing string '$key' in $file")

    private data class SignalKey(
        val type: String,
        val name: String?,
        val scope: String,
        val spanKind: String?,
        val registryId: String,
    ) {
        override fun toString(): String =
            "type=$type" + (name?.let { ", name=$it" } ?: "") + ", registry_id=$registryId" +
                (spanKind?.let { ", span_kind=$it" } ?: "") + ", scope=$scope"
    }

    private data class Signal(
        val type: String,
        val name: String,
        val scope: String,
        val spanKind: String?,
        val attributes: List<Attribute>,
    )

    private data class Attribute(
        val name: String,
        val type: String,
        val provenance: String = "none",
    )

    private data class RegistryAttribute(
        val name: String,
        val required: Boolean,
        val provenance: String,
    )

    private data class Group(
        val id: String,
        val type: String,
        val name: String?,
        val spanKind: String?,
        val local: Boolean,
        val attributes: List<RegistryAttribute>,
    )
}
