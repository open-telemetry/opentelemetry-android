/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.features.diskbuffering

import android.util.Log
import io.opentelemetry.android.common.RumConstants.OTEL_RUM_LOG_TAG
import java.io.File
import java.util.concurrent.TimeUnit

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val DEFAULT_MAX_CACHE_SIZE: Int = 10 * 1024 * 1024

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val MAX_CACHE_FILE_SIZE: Int = 1024 * 1024

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val DEFAULT_MAX_FILE_AGE_FOR_WRITE_MS = 30L

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val DEFAULT_MIN_FILE_AGE_FOR_READ_MS = 33L

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val DEFAULT_MAX_FILE_AGE_FOR_READ_MS = 18L

@Deprecated("This constant is an implementation detail and will be removed in 2.0.0.")
const val DEFAULT_EXPORT_PERIOD_S = 10L

@Deprecated(
    "Use the diskBuffering { ... } configuration block in OpenTelemetryRumInitializer.initialize() instead. " +
        "This class will be removed in 2.0.0.",
)
data class DiskBufferingConfig
    @JvmOverloads
    constructor(
        val enabled: Boolean = false,
        val maxCacheSize: Int = DEFAULT_MAX_CACHE_SIZE,
        val maxFileAgeForWriteMillis: Long = TimeUnit.SECONDS.toMillis(DEFAULT_MAX_FILE_AGE_FOR_WRITE_MS),
        val minFileAgeForReadMillis: Long = TimeUnit.SECONDS.toMillis(DEFAULT_MIN_FILE_AGE_FOR_READ_MS),
        val maxFileAgeForReadMillis: Long = TimeUnit.HOURS.toMillis(DEFAULT_MAX_FILE_AGE_FOR_READ_MS),
        val maxCacheFileSize: Int = MAX_CACHE_FILE_SIZE,
        @Deprecated("This option has no effect and will be removed in a future release.")
        val debugEnabled: Boolean = false,
        /**
         * The directory where the SDK stores the buffered signals before they are exported. If
         * `null`, a default directory inside the application's cache directory will be used.
         */
        val signalsBufferDir: File? = null,
        /**
         * How often the exporter wakes up to read buffered signals from disk and send them.
         */
        val exportPeriodMillis: Long = TimeUnit.SECONDS.toMillis(DEFAULT_EXPORT_PERIOD_S),
    ) {
        companion object {
            /**
             * Convenience factory method that validates the min/max and fixes
             * those up if needed. Users should prefer this method over the
             * vanilla non-validating constructor.
             */
            @JvmOverloads
            @JvmStatic
            fun create(
                enabled: Boolean = false,
                maxCacheSize: Int = DEFAULT_MAX_CACHE_SIZE,
                maxFileAgeForWriteMillis: Long = TimeUnit.SECONDS.toMillis(30),
                minFileAgeForReadMillis: Long = TimeUnit.SECONDS.toMillis(33),
                maxFileAgeForReadMillis: Long = TimeUnit.HOURS.toMillis(18),
                maxCacheFileSize: Int = MAX_CACHE_FILE_SIZE,
                debugEnabled: Boolean = false,
                signalsBufferDir: File? = null,
                exportPeriodMillis: Long = TimeUnit.SECONDS.toMillis(DEFAULT_EXPORT_PERIOD_S),
            ): DiskBufferingConfig {
                var minRead = minFileAgeForReadMillis
                if (minFileAgeForReadMillis <= maxFileAgeForWriteMillis) {
                    minRead = maxFileAgeForWriteMillis + 5
                    Log.w(OTEL_RUM_LOG_TAG, "minFileAgeForReadMillis must be greater than maxFileAgeForWriteMillis")
                    Log.w(OTEL_RUM_LOG_TAG, "overriding minFileAgeForReadMillis from $minFileAgeForReadMillis to $minRead")
                }
                var exportPeriod = exportPeriodMillis
                if (exportPeriod <= 0) {
                    exportPeriod = TimeUnit.SECONDS.toMillis(DEFAULT_EXPORT_PERIOD_S)
                    Log.w(OTEL_RUM_LOG_TAG, "exportPeriodMillis must be greater than 0")
                    Log.w(OTEL_RUM_LOG_TAG, "overriding exportPeriodMillis from $exportPeriodMillis to $exportPeriod")
                }
                return DiskBufferingConfig(
                    enabled = enabled,
                    maxCacheSize = maxCacheSize,
                    maxFileAgeForWriteMillis = maxFileAgeForWriteMillis,
                    minFileAgeForReadMillis = minRead,
                    maxFileAgeForReadMillis = maxFileAgeForReadMillis,
                    maxCacheFileSize = maxCacheFileSize,
                    debugEnabled = debugEnabled,
                    signalsBufferDir = signalsBufferDir,
                    exportPeriodMillis = exportPeriod,
                )
            }
        }
    }
