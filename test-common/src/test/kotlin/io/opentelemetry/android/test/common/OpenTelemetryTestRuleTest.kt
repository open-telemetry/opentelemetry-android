/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.test.common

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.SpanKind
import kotlinx.serialization.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

class OpenTelemetryTestRuleTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun capturesOnlySignalMetadataFromSuccessfulTests() {
        val rule = OpenTelemetryTestRule(true, directory.resolve("observations"))
        evaluate(rule) {
            val span =
                rule.openTelemetry
                    .getTracer("test.scope")
                    .spanBuilder("test span")
                    .setSpanKind(SpanKind.CLIENT)
                    .startSpan()
            span.setAttribute("text", "private value")
            span.setAttribute("count", 123456L)
            span.setAttribute("ratio", 0.123456)
            span.setAttribute("enabled", true)
            span.setAttribute(AttributeKey.stringArrayKey("texts"), listOf("private value"))
            span.setAttribute(AttributeKey.longArrayKey("counts"), listOf(123456L))
            span.setAttribute(AttributeKey.doubleArrayKey("ratios"), listOf(0.123456))
            span.setAttribute(AttributeKey.booleanArrayKey("flags"), listOf(true))
            span.end()
            rule.openTelemetry
                .getTracer("test.scope")
                .spanBuilder("unfinished span")
                .startSpan()
            val logger = rule.openTelemetry.logsBridge.get("test.scope")
            logger
                .logRecordBuilder()
                .setEventName("test.event")
                .setAttribute("text", "private value")
                .emit()
            logger.logRecordBuilder().setBody("private body").emit()
            assertThat(rule.logRecords).hasSize(2)
        }

        val files = directory.walkTopDown().filter { it.isFile }.toList()
        assertThat(files).hasSize(1)
        assertThat(files.single().name).endsWith(".telemetry.json")
        assertThat(Json.parseToJsonElement(files.single().readText())).isEqualTo(
            Json.parseToJsonElement(
                """
                {"signals":[
                  {"type":"span","name":"test span","scope":"test.scope","span_kind":"client","attributes":[
                    {"name":"count","type":"int"},{"name":"counts","type":"int[]"},
                    {"name":"enabled","type":"boolean"},{"name":"flags","type":"boolean[]"},
                    {"name":"ratio","type":"double"},{"name":"ratios","type":"double[]"},
                    {"name":"text","type":"string"},{"name":"texts","type":"string[]"}]},
                  {"type":"event","name":"test.event","scope":"test.scope","attributes":[{"name":"text","type":"string"}]},
                  {"type":"log","name":"","scope":"test.scope","attributes":[]}
                ]}
                """.trimIndent(),
            ),
        )
        evaluate(rule) {}
        assertThat(
            directory
                .walkTopDown()
                .filter { it.isFile }
                .map { Json.parseToJsonElement(it.readText()) }
                .toList(),
        ).contains(Json.parseToJsonElement("""{"signals":[]}"""))
    }

    @Test
    fun disabledCaptureWritesNothing() {
        val rule = OpenTelemetryTestRule(false, directory)
        evaluate(rule) {
            rule.openTelemetry
                .getTracer("test")
                .spanBuilder("span")
                .startSpan()
                .end()
        }
        evaluate(OpenTelemetryTestRule(false, null)) {}
        assertThat(directory.listFiles()).isEmpty()
    }

    @Test
    fun failedTestWritesNothing() {
        val rule = OpenTelemetryTestRule(true, directory)
        val failure = IllegalStateException("test failure")
        assertThatThrownBy {
            evaluate(rule) {
                rule.openTelemetry
                    .getTracer("test")
                    .spanBuilder("span")
                    .startSpan()
                    .end()
                throw failure
            }
        }.isSameAs(failure)
        assertThat(directory.listFiles()).isEmpty()
    }

    @Test
    fun enabledCaptureRequiresOutputDirectory() {
        assertThatThrownBy { evaluate(OpenTelemetryTestRule(true, null)) {} }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("otel.telemetryDocs.outputDirectory")
    }

    private fun evaluate(
        rule: OpenTelemetryTestRule,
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
