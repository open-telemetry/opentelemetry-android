/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.nativecrash

internal object NativeCrashJni {
    @JvmStatic external fun installWithSession(
        crashRecordPath: String,
        crashSnapshotPath: String,
        sessionProperty: ByteArray?,
    ): Boolean

    @JvmStatic external fun updateSession(
        sessionProperty: ByteArray?,
        verifyBindingOnly: Boolean,
    )
}

private const val SESSION_PREFIX = "session.id="
private const val MAX_PROPERTY_BYTES = 4096
private val unknownSessionProperty = (SESSION_PREFIX + "\n").toByteArray(Charsets.US_ASCII)

// Custom providers can return multiline or non-ASCII IDs. Bound the signal handler's write
// without truncating an ID and accidentally attributing a crash to a different session.
internal fun sessionMarkerProperty(id: String?): ByteArray {
    if (id == null || id.length > MAX_PROPERTY_BYTES - SESSION_PREFIX.length - 1 || id.isBlank()) return unknownSessionProperty
    return buildString {
        append(SESSION_PREFIX)
        for (c in id) {
            if (c in '!'..'~' && c != '\\') {
                append(c)
            } else {
                append("\\u")
                append(c.code.toString(16).padStart(4, '0'))
            }
            if (length >= MAX_PROPERTY_BYTES) return unknownSessionProperty
        }
        append('\n')
    }.toByteArray(Charsets.US_ASCII)
}
