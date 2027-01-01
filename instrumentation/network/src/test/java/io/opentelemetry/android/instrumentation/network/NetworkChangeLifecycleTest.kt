/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.network

import android.app.Activity
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.startup.InitializationProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.internal.services.Services
import io.opentelemetry.android.internal.services.network.CurrentNetworkProvider
import io.opentelemetry.android.internal.services.network.NetworkProviderHolder
import io.opentelemetry.android.semconv.events.NetworkChangeEvent.Companion.NETWORK_CHANGE_EVENT_NAME
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.Executors

@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
@RunWith(AndroidJUnit4::class)
class NetworkChangeLifecycleTest {
    @get:Rule
    val otel = OpenTelemetryRule.create()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val rum = mockk<OpenTelemetryRum>()
    private var instrumentation = NetworkChangeInstrumentation()
    private val worker = Executors.newSingleThreadExecutor()

    private val lifecycle = ProcessLifecycleOwner.get().lifecycle

    @Test
    fun networkChangesFollowProcessLifecycleWhenInstalledBeforeAndAfterFirstStart() {
        if (lifecycle.currentState == Lifecycle.State.INITIALIZED) {
            Robolectric.setupContentProvider(InitializationProvider::class.java)
        }
        assertThat(lifecycle.currentState).isEqualTo(Lifecycle.State.CREATED)
        every { rum.openTelemetry } returns otel.openTelemetry
        instrumentation.install(app, rum)

        notifyNetwork { onLost(it) }
        assertThat(NetworkProviderHolder.get(app).currentNetwork).isEqualTo(CurrentNetworkProvider.NO_NETWORK)
        assertThat(otel.logRecords).isEmpty()

        Robolectric.buildActivity(Activity::class.java).create().start().use { activity ->
            assertThat(lifecycle.currentState).isEqualTo(Lifecycle.State.STARTED)
            notifyNetwork { onAvailable(it) }
            assertThat(otel.logRecords).hasSize(1)
            assertThat(otel.logRecords.single()).hasEventName(NETWORK_CHANGE_EVENT_NAME)

            instrumentation.uninstall(app, rum)
            instrumentation = NetworkChangeInstrumentation()
            instrumentation.install(app, rum)
            notifyNetwork { onLost(it) }
            assertThat(otel.logRecords).hasSize(2)

            activity.resume().pause().stop()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertThat(lifecycle.currentState).isEqualTo(Lifecycle.State.CREATED)
            notifyNetwork { onAvailable(it) }
            assertThat(otel.logRecords).hasSize(2)

            activity.restart().start().resume()
            notifyNetwork { onLost(it) }
            assertThat(otel.logRecords).hasSize(3)
        }
    }

    @After
    fun tearDown() {
        worker.shutdownNow()
        instrumentation.uninstall(app, rum)
        NetworkProviderHolder.close()
        Services.get(app).close()
    }

    private fun notifyNetwork(change: ConnectivityManager.NetworkCallback.(Network) -> Unit) {
        val connectivity = checkNotNull(app.getSystemService(ConnectivityManager::class.java))
        val callback = shadowOf(connectivity).networkCallbacks.single()
        val network = checkNotNull(connectivity.activeNetwork)
        worker.submit { callback.change(network) }.get()
    }
}
