/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.applifecycle

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedAppLifecycleTest {
    @Test
    fun `shared instance is reused until reset`() {
        val first = AppLifecycle.get()
        assertThat(AppLifecycle.get()).isSameAs(first)

        AppLifecycle.reset()

        assertThat(AppLifecycle.get()).isNotSameAs(first)
        AppLifecycle.reset()
    }
}
