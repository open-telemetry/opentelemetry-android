/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.internal.services.storage

import java.io.File

internal interface CacheStorage : AutoCloseable {
    val cacheDir: File
}
