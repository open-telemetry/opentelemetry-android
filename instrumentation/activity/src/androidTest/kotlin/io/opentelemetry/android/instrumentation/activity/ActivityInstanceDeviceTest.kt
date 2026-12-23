/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.activity

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.internal.services.Services
import io.opentelemetry.android.semconv.ActivityAttributes.ACTIVITY_NAME_KEY
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.trace.TracerProvider
import io.opentelemetry.context.propagation.ContextPropagators
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActivityInstanceDeviceTest {
    @Test
    fun sameClassActivityInstancesExportTheirOwnScreenNames() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val androidInstrumentation = InstrumentationRegistry.getInstrumentation()
        val exporter = InMemorySpanExporter.create()
        val provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()
        val rum =
            object : OpenTelemetryRum {
                override val openTelemetry =
                    object : OpenTelemetry {
                        override fun getTracerProvider(): TracerProvider = provider

                        override fun getPropagators(): ContextPropagators = ContextPropagators.noop()
                    }
                override val sessionProvider = SessionProvider.getNoop()

                @Suppress("OVERRIDE_DEPRECATION")
                override val clock = Clock.getDefault()

                override fun emitEvent(
                    eventName: String,
                    body: String,
                    attributes: Attributes,
                ) = Unit

                override fun shutdown() = Unit
            }
        val instrumentation = ActivityLifecycleInstrumentation()
        instrumentation.setScreenNameExtractor { (it as Activity).intent.getStringExtra("screen") ?: "unknown" }
        androidInstrumentation.runOnMainSync { instrumentation.install(application, rum) }

        try {
            val firstIntent = Intent(application, ScreenActivity::class.java).putExtra("screen", "Product A")
            val secondIntent = Intent(application, ScreenActivity::class.java).putExtra("screen", "Product B")
            ActivityScenario.launch<ScreenActivity>(firstIntent).use { first ->
                lateinit var firstActivity: ScreenActivity
                first.onActivity { firstActivity = it }
                ActivityScenario.launch<ScreenActivity>(secondIntent).use { second ->
                    second.onActivity { assertThat(it).isNotSameAs(firstActivity) }
                }
            }

            val creationSpans =
                exporter.finishedSpanItems.filter { span ->
                    span.attributes.get(ACTIVITY_NAME_KEY) == ScreenActivity::class.java.simpleName &&
                        span.events.any { it.name == "activityCreated" }
                }
            assertThat(creationSpans.map { it.attributes.get(stringKey("app.screen.name")) })
                .containsExactly("Product A", "Product B")
            val startupSpans = exporter.finishedSpanItems.filter { it.name == "AppStart" }
            assertThat(startupSpans.map { it.attributes.get(stringKey("start.type")) })
                .contains("cold", "warm")
        } finally {
            androidInstrumentation.runOnMainSync {
                instrumentation.uninstall(application, rum)
                Services.get(application).close()
            }
            provider.close()
        }
    }
}

class ScreenActivity : Activity()
