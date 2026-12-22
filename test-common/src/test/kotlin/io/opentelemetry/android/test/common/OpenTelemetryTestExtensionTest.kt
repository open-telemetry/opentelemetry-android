/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.api.GlobalOpenTelemetry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Optional

class OpenTelemetryTestExtensionTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun capturesSuccessfulTestsBeforeResetting() {
        val extension = OpenTelemetryTestExtension(true, directory)
        val context = context()
        extension.beforeAll(context)
        try {
            extension.beforeEach(context)
            GlobalOpenTelemetry
                .getTracer("global.scope")
                .spanBuilder("global span")
                .startSpan()
                .end()
            assertThat(extension.spans).hasSize(1)
            emit(extension)
            extension.afterEach(context)
            assertThat(directory.listFiles()).hasSize(1)
            assertThat(directory.listFiles()!!.single().readText()).contains("test span", "test.event")
            assertThat(extension.spans).isEmpty()
            assertThat(extension.logRecords).isEmpty()

            extension.beforeEach(context)
            extension.afterEach(context)
            assertThat(directory.listFiles()!!.map { it.readText() }).contains("""{"signals":[]}""")
        } finally {
            extension.afterAll(context)
        }
    }

    @Test
    fun disabledCaptureWritesNothingAndResets() {
        val extension = OpenTelemetryTestExtension(false, directory)
        emit(extension)
        extension.afterEach(context())
        OpenTelemetryTestExtension(false, null).afterEach(context())
        assertThat(directory.listFiles()).isEmpty()
        assertThat(extension.spans).isEmpty()
        assertThat(extension.logRecords).isEmpty()
    }

    @Test
    fun failedTestWritesNothingAndResets() {
        val extension = OpenTelemetryTestExtension(true, directory)
        emit(extension)
        extension.afterEach(context(IllegalStateException("test failure")))
        assertThat(directory.listFiles()).isEmpty()
        assertThat(extension.spans).isEmpty()
        assertThat(extension.logRecords).isEmpty()
    }

    @Test
    fun enabledCaptureRequiresOutputDirectoryAndStillResets() {
        val extension = OpenTelemetryTestExtension(true, null)
        emit(extension)
        assertThatThrownBy { extension.afterEach(context()) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("otel.telemetryDocs.outputDirectory")
        assertThat(extension.spans).isEmpty()
        assertThat(extension.logRecords).isEmpty()
    }

    @Test
    fun forwardsSdkClearsAndResetsBeforeTests() {
        val extension = OpenTelemetryTestExtension.create()
        emit(extension)
        assertThat(extension.spans).hasSize(1)
        assertThat(extension.logRecords).hasSize(1)
        extension.clearSpans()
        extension.clearLogRecords()
        assertThat(extension.spans).isEmpty()
        assertThat(extension.logRecords).isEmpty()
        emit(extension)
        extension.beforeEach(context())
        assertThat(extension.spans).isEmpty()
        assertThat(extension.logRecords).isEmpty()
    }

    private fun emit(extension: OpenTelemetryTestExtension) {
        extension.openTelemetry
            .getTracer("test.scope")
            .spanBuilder("test span")
            .startSpan()
            .end()
        extension.openTelemetry.logsBridge
            .get("test.scope")
            .logRecordBuilder()
            .setEventName("test.event")
            .emit()
    }

    private fun context(failure: Throwable? = null): ExtensionContext =
        mockk {
            every { executionException } returns Optional.ofNullable(failure)
            val parentContext = mockk<ExtensionContext>()
            every { parentContext.testClass } returns Optional.empty()
            every { parent } returns Optional.of(parentContext)
        }
}
