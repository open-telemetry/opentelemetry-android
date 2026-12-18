/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation

import org.gradle.api.provider.ListProperty

abstract class TelemetryDocsExtension {
    abstract val scopeNames: ListProperty<String>

    fun scopeNames(vararg names: String) {
        scopeNames.addAll(*names)
    }
}
