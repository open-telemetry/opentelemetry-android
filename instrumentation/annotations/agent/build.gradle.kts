/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android @WithSpan build-time instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.annotations.agent"
}

dependencies {
    implementation(project(":instrumentation:annotations:library"))
    implementation(libs.byteBuddy)
    implementation(platform(libs.opentelemetry.platform.alpha))
    implementation(libs.opentelemetry.instrumentation.annotations)
    testImplementation(project(":instrumentation:android-instrumentation"))
}
