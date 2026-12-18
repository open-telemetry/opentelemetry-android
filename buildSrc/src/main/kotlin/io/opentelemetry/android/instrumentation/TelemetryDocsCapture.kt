/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.OutputDirectory
import org.gradle.process.CommandLineArgumentProvider
import javax.inject.Inject

abstract class TelemetryDocsCapture
    @Inject
    constructor(
        private val files: FileSystemOperations,
    ) : CommandLineArgumentProvider,
        Action<Task> {
        @get:OutputDirectory
        abstract val outputDirectory: DirectoryProperty

        override fun asArguments(): Iterable<String> =
            listOf(
                "-D${TelemetryDocsConstants.COLLECT_PROPERTY}=true",
                "-D${TelemetryDocsConstants.OUTPUT_PROPERTY}=${outputDirectory.get().asFile.absolutePath}",
            )

        override fun execute(task: Task) {
            files.delete { delete(outputDirectory) }
        }
    }
