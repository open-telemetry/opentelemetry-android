/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import io.opentelemetry.api.common.AttributeKey
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class OpenTelemetryRumRuleTest {
    @get:Rule
    val directory = TemporaryFolder()

    private lateinit var originalArguments: Bundle

    @Before
    fun saveArguments() {
        originalArguments = InstrumentationRegistry.getArguments()
    }

    @After
    fun restoreArguments() {
        InstrumentationRegistry.registerInstance(InstrumentationRegistry.getInstrumentation(), originalArguments)
    }

    @Test
    fun capturesSpansAndLogsWithoutAmbientAttributes() {
        setArguments("true")
        val rule = OpenTelemetryRumRule()
        evaluate(rule) {
            rule.getSpan().setAttribute("test.attribute", "private value").end()
            rule.openTelemetryRum.openTelemetry.logsBridge
                .get("test.scope")
                .logRecordBuilder()
                .setBody("private body")
                .emit()
        }
        val observation =
            directory.root
                .listFiles()!!
                .single()
                .readText()
        assertThat(observation)
            .contains("\"type\":\"span\"", "\"type\":\"log\"", "test.attribute")
            .doesNotContain("session.id", "app.screen.name", "network.connection.", "private value", "private body")
    }

    @Test
    fun defaultAndDisabledCapturePreserveSessionAttributes() {
        for (flag in listOf(null, "false")) {
            setArguments(flag)
            val rule = OpenTelemetryRumRule()
            evaluate(rule) { rule.getSpan().end() }
            assertThat(
                rule.inMemorySpanExporter.finishedSpanItems
                    .single()
                    .attributes
                    .get(AttributeKey.stringKey("session.id")),
            ).isNotNull()
        }
        assertThat(directory.root.listFiles()).isEmpty()
    }

    @Test
    fun failedTestWritesNothing() {
        setArguments("true")
        val rule = OpenTelemetryRumRule()
        val failure = IllegalStateException("test failure")
        assertThatThrownBy {
            evaluate(rule) {
                rule.getSpan().end()
                throw failure
            }
        }.isSameAs(failure)
        assertThat(directory.root.listFiles()).isEmpty()
    }

    @Test
    fun collectionRequiresAdditionalOutputDirectory() {
        setArguments("true", includeOutputDirectory = false)
        assertThatThrownBy { evaluate(OpenTelemetryRumRule()) {} }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("additionalTestOutputDir")
    }

    private fun setArguments(
        flag: String?,
        includeOutputDirectory: Boolean = true,
    ) {
        val arguments = Bundle()
        flag?.let { arguments.putString("collectTelemetryDocs", it) }
        if (includeOutputDirectory) {
            arguments.putString("additionalTestOutputDir", directory.root.absolutePath)
        }
        InstrumentationRegistry.registerInstance(InstrumentationRegistry.getInstrumentation(), arguments)
    }

    private fun evaluate(
        rule: OpenTelemetryRumRule,
        body: () -> Unit,
    ) {
        rule
            .apply(
                object : Statement() {
                    override fun evaluate() = body()
                },
                Description.createTestDescription(javaClass, "capture"),
            ).evaluate()
    }
}
