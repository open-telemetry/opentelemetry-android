/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android @WithSpan instrumentation library"

android {
    namespace = "io.opentelemetry.android.annotations.library"
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha))
    implementation(project(":instrumentation:android-instrumentation"))
}
