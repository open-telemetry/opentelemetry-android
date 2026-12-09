/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.nativecrash

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NativeCrashPreparationCompatibilityTest {
    @Before
    fun loadLibrary() {
        System.loadLibrary("otel_android_native_crash")
    }

    @Test
    fun preparesHeaderModulesAndPathsBeforePublishing() {
        assertThat(NativeCrashPreparationTestJni.check(0)).isTrue()
    }

    @Test
    fun failedInstallationStaysUnpublishedAndCanRetry() {
        assertThat(NativeCrashPreparationTestJni.check(1)).isTrue()
    }

    @Test
    fun moduleFailureStillInstallsMarkerCapture() {
        assertThat(NativeCrashPreparationTestJni.check(2)).isTrue()
    }

    @Test
    fun missingEmptyAndOversizedPathsStillInstallMarkerCapture() {
        assertThat(NativeCrashPreparationTestJni.check(3)).isTrue()
    }

    @Test
    fun acceptsTheLongestPathThatLeavesSpaceForTemporarySuffix() {
        assertThat(NativeCrashPreparationTestJni.check(4)).isTrue()
    }

    @Test
    fun publishedStateCannotBeOverwritten() {
        assertThat(NativeCrashPreparationTestJni.check(5)).isTrue()
    }

    @Test
    fun jniInstallationPreparesOnceWithoutWritingASnapshot() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.cacheDir, "native-preparation").apply { mkdirs() }
        val marker = File(directory, "native-crash-record.properties")
        val snapshot = File(directory, "native-crash-snapshot.bin")

        fun captureSession(): String? {
            assertThat(NativeCrashTestJni.writeCrashMarker(marker.path, 6, 1_000_000_000L)).isTrue()
            return readMarkerSession(marker)
        }
        marker.delete()
        assertThat(NativeCrashJni.configureCapture(marker.absolutePath, snapshot.absolutePath, sessionMarkerProperty("initial"))).isTrue()
        val prepared = requireNotNull(NativeCrashPreparationTestJni.preparedSnapshot())
        assertThat(prepared).hasSize(NativeCrashSnapshotLayout.RECORD_SIZE)
        val ignored = sessionMarkerProperty("rejected")
        assertThat(NativeCrashJni.configureCapture(null, snapshot.absolutePath, ignored)).isFalse()
        assertThat(NativeCrashJni.configureCapture(marker.absolutePath, "/different-snapshot", ignored)).isFalse()
        assertThat(NativeCrashJni.configureCapture("/different-marker", snapshot.absolutePath, ignored)).isFalse()
        assertThat(NativeCrashPreparationTestJni.preparedSnapshot()).isEqualTo(prepared)
        assertThat(marker).doesNotExist()
        assertThat(snapshot).doesNotExist()
        assertThat(File(snapshot.path + ".tmp")).doesNotExist()
        assertThat(captureSession()).isEqualTo("initial")
        assertThat(NativeCrashJni.configureCapture(marker.absolutePath, snapshot.absolutePath, sessionMarkerProperty("new SDK"))).isTrue()
        assertThat(NativeCrashPreparationTestJni.preparedSnapshot()).isEqualTo(prepared)
        assertThat(snapshot).doesNotExist()
        assertThat(File(snapshot.path + ".tmp")).doesNotExist()
        assertThat(readMarkerSession(marker)).isEqualTo("initial")
        assertThat(captureSession()).isEqualTo("new SDK")
        assertThat(NativeCrashJni.configureCapture(null, null, sessionMarkerProperty("expired"))).isTrue()
        assertThat(NativeCrashJni.configureCapture(null, null, null)).isTrue()
        assertThat(captureSession()).isEmpty()
        val oversizedSeed = sessionMarkerProperty("x".repeat(501))
        assertThat(NativeCrashJni.configureCapture(marker.absolutePath, snapshot.absolutePath, oversizedSeed)).isTrue()
        assertThat(captureSession()).isEmpty()
        assertThat(NativeCrashJni.configureCapture(marker.absolutePath, snapshot.absolutePath, null)).isTrue()
        assertThat(captureSession()).isNull()
    }
}

internal object NativeCrashPreparationTestJni {
    @JvmStatic external fun check(scenario: Int): Boolean

    @JvmStatic external fun preparedSnapshot(): ByteArray?
}
