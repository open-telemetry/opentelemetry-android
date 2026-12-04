/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package io.opentelemetry.instrumentation.compose.navigation

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.test.common.openTelemetryKotlin
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.sdk.common.Clock
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Emitted by the generated AppNavigationCompleteEvent (semconv/model/android/events.yaml).
internal const val NAVIGATION_EVENT_NAME = "app.navigation.complete"
internal const val DESTINATION_NAME_KEY = "app.navigation.destination.name"

@RunWith(AndroidJUnit4::class)
class NavigationEmitterTest {
    private lateinit var openTelemetryRule: OpenTelemetryRule
    private lateinit var navigationEmitter: NavigationEmitter

    @Before
    fun setup() {
        openTelemetryRule = OpenTelemetryRule.create()
        navigationEmitter =
            NavigationEmitter(
                openTelemetryRule.openTelemetryKotlin
                    .loggerProvider
                    .getLogger(INSTRUMENTATION_SCOPE_NAME),
            )
    }

    @Test
    fun `emits a navigation event carrying the destination name`() {
        navigationEmitter.onNavigation("home")

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(1)
        assertThat(events[0])
            .hasEventName(NAVIGATION_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(DESTINATION_NAME_KEY), "home"),
            )
    }

    @Test
    fun `resolves its logger from an OpenTelemetryRum instance`() {
        val rum =
            mockk<OpenTelemetryRum> {
                every { openTelemetry } returns openTelemetryRule.openTelemetry
                every { clock } returns Clock.getDefault()
            }

        NavigationEmitter(rum).onNavigation("home")

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(1)
        assertThat(events[0])
            .hasEventName(NAVIGATION_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(DESTINATION_NAME_KEY), "home"),
            )
    }

    @Test
    fun `emits one event per onNavigation invocation`() {
        navigationEmitter.onNavigation("home")
        navigationEmitter.onNavigation("cart")

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)
        assertThat(events[0])
            .hasEventName(NAVIGATION_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(DESTINATION_NAME_KEY), "home"),
            )
        assertThat(events[1])
            .hasEventName(NAVIGATION_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(DESTINATION_NAME_KEY), "cart"),
            )
    }
}
