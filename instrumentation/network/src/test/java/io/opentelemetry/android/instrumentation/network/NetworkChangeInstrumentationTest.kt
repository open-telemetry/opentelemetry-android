/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(IncubatingApi::class)

package io.opentelemetry.android.instrumentation.network

import android.app.Application
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.internal.services.Services
import io.opentelemetry.android.internal.services.applifecycle.AppLifecycle
import io.opentelemetry.android.internal.services.applifecycle.ApplicationStateListener
import io.opentelemetry.android.internal.services.network.Carrier
import io.opentelemetry.android.internal.services.network.CurrentNetwork
import io.opentelemetry.android.internal.services.network.CurrentNetworkProvider
import io.opentelemetry.android.internal.services.network.NetworkChangeListener
import io.opentelemetry.android.internal.services.network.NetworkProviderHolder
import io.opentelemetry.android.internal.services.network.NetworkState
import io.opentelemetry.android.semconv.NetworkAttributes.NETWORK_STATUS_KEY
import io.opentelemetry.android.semconv.events.NetworkChangeEvent.Companion.NETWORK_CHANGE_EVENT_NAME
import io.opentelemetry.android.semconv.internal.SemconvCompat
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.logs.Logger
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CARRIER_ICC
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CARRIER_MCC
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CARRIER_MNC
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CARRIER_NAME
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CONNECTION_SUBTYPE
import io.opentelemetry.kotlin.semconv.NetworkAttributes.NETWORK_CONNECTION_TYPE
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

@Config(sdk = [Build.VERSION_CODES.P])
@RunWith(AndroidJUnit4::class)
@ExtendWith(MockKExtension::class)
class NetworkChangeInstrumentationTest {
    private lateinit var otelTesting: OpenTelemetryRule

    @MockK
    lateinit var currentNetworkProvider: CurrentNetworkProvider

    @MockK
    lateinit var appLifecycle: AppLifecycle

    private val registeredListener = slot<ApplicationStateListener>()

    @Before
    fun setUp() {
        otelTesting = OpenTelemetryRule.create()
        MockKAnnotations.init(this, relaxUnitFun = true)
        every { appLifecycle.registerListener(capture(registeredListener)) } returns Unit
    }

    @After
    fun tearDown() {
        NetworkProviderHolder.set(null)
        Services.set(null)
        SemconvCompat.useLatestExperimental = true
    }

    @Test
    fun networkAvailable_wifi() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }
        val listener = networkChangeListenerSlot.captured

        listener.onNetworkChange(CurrentNetwork(NetworkState.TRANSPORT_WIFI))

        val events = otelTesting.logRecords
        assertThat(events).hasSize(1)
        val event = events[0]
        assertThat(event)
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "wifi"),
            )
    }

    @Test
    fun networkAvailable_cellular() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }
        val listener = networkChangeListenerSlot.captured

        val network =
            CurrentNetwork(
                state = NetworkState.TRANSPORT_CELLULAR,
                subType = "LTE",
                carrier = Carrier(206, "ShadyTel", "usa", "omg", "US"),
            )

        listener.onNetworkChange(network)

        val events = otelTesting.logRecords
        assertThat(events).hasSize(1)
        val event = events[0]
        assertThat(event)
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "cell"),
                equalTo(stringKey(NETWORK_CONNECTION_SUBTYPE), "LTE"),
                equalTo(stringKey(NETWORK_CARRIER_NAME), "ShadyTel"),
                equalTo(stringKey(NETWORK_CARRIER_ICC), "US"),
                equalTo(stringKey(NETWORK_CARRIER_MCC), "usa"),
                equalTo(stringKey(NETWORK_CARRIER_MNC), "omg"),
            )
    }

    @Test
    fun networkLost() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }
        val listener = networkChangeListenerSlot.captured

        listener.onNetworkChange(CurrentNetwork(NetworkState.NO_NETWORK_AVAILABLE))

        val events = otelTesting.logRecords
        assertThat(events).hasSize(1)
        val event = events[0]
        assertThat(event)
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "unavailable"),
            )
    }

    @Test
    fun noEventsPlease() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val appStateListener = slot<ApplicationStateListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
            appLifecycle.registerListener(capture(appStateListener))
        }
        val networkListener = networkChangeListenerSlot.captured
        val applicationListener = appStateListener.captured

        applicationListener.onApplicationBackgrounded()

        networkListener.onNetworkChange(
            CurrentNetwork(NetworkState.NO_NETWORK_AVAILABLE),
        )
        assertThat(otelTesting.logRecords).isEmpty()
        networkListener.onNetworkChange(
            CurrentNetwork(state = NetworkState.TRANSPORT_CELLULAR, subType = "LTE"),
        )
        assertThat(otelTesting.logRecords).isEmpty()

        applicationListener.onApplicationForegrounded()

        networkListener.onNetworkChange(
            CurrentNetwork(NetworkState.NO_NETWORK_AVAILABLE),
        )
        assertThat(otelTesting.logRecords).hasSize(1)
        val event = otelTesting.logRecords[0]
        assertThat(event)
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "unavailable"),
            )
    }

    @Test
    @Suppress("DEPRECATION")
    fun legacySemconv_networkLost() {
        SemconvCompat.useLatestExperimental = false
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }

        networkChangeListenerSlot.captured.onNetworkChange(
            CurrentNetwork(NetworkState.NO_NETWORK_AVAILABLE),
        )

        assertThat(otelTesting.logRecords.single())
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(NETWORK_STATUS_KEY, "lost"),
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "unavailable"),
            )
    }

    @Test
    @Suppress("DEPRECATION")
    fun legacySemconv_networkAvailable() {
        SemconvCompat.useLatestExperimental = false
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        NetworkChangeInstrumentation().install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }

        networkChangeListenerSlot.captured.onNetworkChange(
            CurrentNetwork(NetworkState.TRANSPORT_WIFI),
        )

        assertThat(otelTesting.logRecords.single())
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(NETWORK_STATUS_KEY, "available"),
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "wifi"),
            )
    }

    @Test
    fun uninstall() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val appStateListenerSlot = slot<ApplicationStateListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        val instrumentation = NetworkChangeInstrumentation()
        instrumentation.install(context, openTelemetryRum)

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
            appLifecycle.registerListener(capture(appStateListenerSlot))
        }

        instrumentation.uninstall(context, openTelemetryRum)

        verify {
            currentNetworkProvider.removeNetworkChangeListener(networkChangeListenerSlot.captured)
            appLifecycle.unregisterListener(appStateListenerSlot.captured)
        }
    }

    @Test
    fun uninstallBeforeInstall() {
        val (context, openTelemetryRum) = createTestDependencies()
        val instrumentation = NetworkChangeInstrumentation()

        instrumentation.uninstall(context, openTelemetryRum)

        verify(exactly = 0) {
            currentNetworkProvider.removeNetworkChangeListener(any())
            appLifecycle.unregisterListener(any())
        }
    }

    @Test
    fun reinstallationDoesNotDuplicateExtractors() {
        val networkChangeListenerSlots = mutableListOf<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        val instrumentation = NetworkChangeInstrumentation()

        val customExtractor =
            NetworkAttributesExtractor { builder, _ ->
                builder.put("custom.key", "custom.value")
            }
        instrumentation.addAttributesExtractor(customExtractor)

        instrumentation.install(context, openTelemetryRum)
        instrumentation.uninstall(context, openTelemetryRum)
        instrumentation.install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        // Verify that additionalAttributeExtractors was not polluted with default extractors
        assertThat(instrumentation.additionalAttributeExtractors).containsExactly(customExtractor)

        // Inspect the installed extractors list to ensure default extractor is not duplicated
        val installedExtractors = instrumentation.networkApplicationListener?.installedExtractors
        assertThat(installedExtractors).hasSize(2)
        assertThat(installedExtractors?.filterIsInstance<NetworkChangeAttributesExtractor>()).hasSize(1)

        verify(exactly = 2) {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlots))
        }

        val secondListener = networkChangeListenerSlots.last()
        secondListener.onNetworkChange(CurrentNetwork(NetworkState.TRANSPORT_WIFI))

        val events = otelTesting.logRecords
        assertThat(events).hasSize(1)
        val event = events[0]
        assertThat(event)
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "wifi"),
                equalTo(stringKey("custom.key"), "custom.value"),
            )
    }

    @Test
    fun extractorThrows_eventStillEmittedWithOtherAttributes() {
        val networkChangeListenerSlot = slot<NetworkChangeListener>()
        val (context, openTelemetryRum) = createTestDependencies()
        val instrumentation = NetworkChangeInstrumentation()
        instrumentation.addAttributesExtractor(NetworkAttributesExtractor { _, _ -> error("boom") })
        instrumentation.install(context, openTelemetryRum)
        registeredListener.captured.onApplicationForegrounded()

        verify {
            currentNetworkProvider.addNetworkChangeListener(capture(networkChangeListenerSlot))
        }

        networkChangeListenerSlot.captured.onNetworkChange(
            CurrentNetwork(NetworkState.TRANSPORT_WIFI),
        )

        assertThat(otelTesting.logRecords.single())
            .hasEventName(NETWORK_CHANGE_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(stringKey(NETWORK_CONNECTION_TYPE), "wifi"),
            )
    }

    @Test
    fun emitThrows_doesNotPropagate() {
        val eventLogger = mockk<Logger>()
        every { eventLogger.logRecordBuilder() } throws IllegalStateException("boom")
        val listener =
            NetworkApplicationListener.TracingNetworkChangeListener(
                eventLogger,
                AtomicBoolean(true),
                listOf(NetworkChangeAttributesExtractor()),
            )

        listener.onNetworkChange(CurrentNetwork(NetworkState.TRANSPORT_WIFI))

        verify(exactly = 1) { eventLogger.logRecordBuilder() }
    }

    private fun createTestDependencies(): Pair<Application, OpenTelemetryRum> {
        val app = mockk<Application>()
        val services = mockk<Services>()
        every { services.appLifecycle } returns appLifecycle
        Services.set(services)
        NetworkProviderHolder.set(currentNetworkProvider)
        val openTelemetryRum = mockk<OpenTelemetryRum>()
        every { openTelemetryRum.openTelemetry } returns otelTesting.openTelemetry
        every { openTelemetryRum.sessionProvider } returns mockk<SessionProvider>()
        every { openTelemetryRum.androidClock } returns mockk()
        return Pair(app, openTelemetryRum)
    }
}
