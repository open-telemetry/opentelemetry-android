/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TelemetryDocsModuleTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun `finds nearest instrumentation readme and derives names`() {
        val projects = listOf("view-click" to "view-click", "okhttp3/testing" to "okhttp3", "compose/click" to "compose/click")
        projects.forEach { (project, root) ->
            File(directory, "$root/README.md").apply {
                parentFile.mkdirs()
                writeText("")
            }
            val module = telemetryDocsModule(directory, File(directory, project))
            assertThat(module.name).isEqualTo(root.replace('/', '-'))
            assertThat(module.directory).isEqualTo(File(directory, root))
            assertThat(module.taskName).isEqualTo(
                when (root) {
                    "view-click" -> "mergeViewClickTelemetryDocs"
                    "okhttp3" -> "mergeOkhttp3TelemetryDocs"
                    else -> "mergeComposeClickTelemetryDocs"
                },
            )
        }
    }

    @Test
    fun `fails when instrumentation has no readme`() {
        assertThatThrownBy { telemetryDocsModule(directory, File(directory, "missing/testing")) }
            .hasMessageContaining("No instrumentation README.md")
    }
}
