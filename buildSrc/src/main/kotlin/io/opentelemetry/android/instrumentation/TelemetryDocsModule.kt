/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

import java.io.File

internal data class TelemetryDocsModule(
    val name: String,
    val directory: File,
) {
    val taskName: String
        get() = "merge${name.split('-').joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }}TelemetryDocs"
}

internal fun telemetryDocsModule(
    instrumentationDirectory: File,
    projectDirectory: File,
): TelemetryDocsModule {
    val root = instrumentationDirectory.toPath().normalize()
    var current = projectDirectory.toPath().normalize()
    while (current.startsWith(root) && current != root) {
        if (current.resolve("README.md").toFile().isFile) {
            return TelemetryDocsModule(root.relativize(current).joinToString("-"), current.toFile())
        }
        current = current.parent
    }
    error("No instrumentation README.md found for $projectDirectory under $instrumentationDirectory")
}
