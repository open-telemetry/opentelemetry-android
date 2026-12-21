/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.agent.annotations

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.instrumentation.annotations.WithSpan
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import net.bytebuddy.ByteBuddy
import net.bytebuddy.build.AndroidDescriptor
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy
import net.bytebuddy.pool.TypePool
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.ServiceLoader
import java.util.concurrent.Callable
import kotlin.coroutines.Continuation

class KotlinTask : Runnable {
    @WithSpan
    override fun run() {
        nested()
    }

    @WithSpan("nested", kind = SpanKind.CLIENT)
    private fun nested() {
        check(Span.current().spanContext.isValid)
    }

    @WithSpan
    suspend fun suspended() = Unit
}

class FailingTask : (Throwable) -> Unit {
    @WithSpan
    override fun invoke(error: Throwable): Unit = throw error
}

class WithSpanPluginTest {
    private val plugin = WithSpanPlugin(AndroidDescriptor.Trivial.LOCAL)
    private val exporter = InMemorySpanExporter.create()
    private val sdk =
        OpenTelemetrySdk
            .builder()
            .setTracerProvider(
                SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build(),
            ).build()
    private val rum = mockk<OpenTelemetryRum> { every { openTelemetry } returns sdk }
    private val context = mockk<Context>()
    private val instrumentation = ServiceLoader.load(AndroidInstrumentation::class.java).single { it.name == "annotations" }

    @BeforeEach
    fun install() {
        instrumentation.install(context, rum)
    }

    @AfterEach
    fun uninstall() {
        instrumentation.uninstall(context, rum)
        sdk.close()
    }

    @Test
    fun `nested Kotlin methods inherit and restore the current span`() {
        val task = weave(KotlinTask::class.java) as Runnable
        val parent = sdk.getTracer("test").spanBuilder("parent").startSpan()
        parent.makeCurrent().use {
            task.run()
            assertThat(Span.current()).isSameAs(parent)
        }
        parent.end()
        val spans = exporter.finishedSpanItems
        assertThat(spans.map { it.name }).containsExactly("nested", "KotlinTask.run", "parent")
        assertThat(spans[0].kind).isEqualTo(SpanKind.CLIENT)
        assertThat(spans[0].parentSpanId).isEqualTo(spans[1].spanId)
        assertThat(spans[1].parentSpanId).isEqualTo(parent.spanContext.spanId)
    }

    @Test
    fun `Java method can start a root span and return its result unchanged`() {
        val task = weave(JavaTask::class.java) as Callable<*>
        val parent = sdk.getTracer("test").spanBuilder("parent").startSpan()
        parent.makeCurrent().use {
            val result = task.call()
            val span = exporter.finishedSpanItems.single()
            assertThat(span.name).isEqualTo("JavaTask.call")
            assertThat(span.kind).isEqualTo(SpanKind.INTERNAL)
            assertThat(span.parentSpanContext.isValid).isFalse()
            assertThat(result).isEqualTo(span.spanId)
        }
        parent.end()
    }

    @Test
    fun `exceptions are recorded and propagated`() {
        @Suppress("UNCHECKED_CAST")
        val task = weave(FailingTask::class.java) as (Throwable) -> Unit
        val error = IllegalStateException("failure")
        val before = Span.current()
        assertThatThrownBy { task(error) }.isSameAs(error)
        assertThat(Span.current()).isSameAs(before)
        val span = exporter.finishedSpanItems.single()
        assertThat(span.status.statusCode).isEqualTo(StatusCode.ERROR)
        assertThat(span.events.single().name).isEqualTo("exception")
    }

    @Test
    fun `uninstalled instrumentation leaves the current span alone`() {
        val task = weave(JavaTask::class.java) as Callable<*>
        instrumentation.uninstall(context, rum)
        assertThat(task.call()).isEqualTo(Span.current().spanContext.spanId)
        assertThat(exporter.finishedSpanItems).isEmpty()
    }

    @Test
    fun `suspend methods are left untouched`() {
        val task = weave(KotlinTask::class.java)
        task.javaClass.getMethod("suspended", Continuation::class.java).invoke(task, mockk<Continuation<Unit>>())
        assertThat(exporter.finishedSpanItems).isEmpty()
    }

    private fun weave(type: Class<*>): Any {
        val locator = ClassFileLocator.ForClassLoader.of(type.classLoader)
        val description =
            TypePool.Default
                .of(locator)
                .describe(type.name)
                .resolve()
        assertThat(plugin.matches(description)).isTrue()
        assertThat(WithSpanPlugin(AndroidDescriptor.Trivial.EXTERNAL).matches(description)).isFalse()
        val builder = ByteBuddy().redefine<Any>(description, locator)
        return plugin
            .apply(builder, description, locator)
            .make()
            .load(type.classLoader, ClassLoadingStrategy.Default.CHILD_FIRST)
            .loaded
            .getDeclaredConstructor()
            .newInstance()
    }
}
