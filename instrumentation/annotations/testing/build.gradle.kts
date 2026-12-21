/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("otel.android-app-conventions")
    id("net.bytebuddy.byte-buddy-gradle-plugin")
}

android {
    namespace = "io.opentelemetry.android.annotations.test"
}

dependencies {
    byteBuddy(project(":instrumentation:annotations:agent"))
    implementation(project(":instrumentation:annotations:library"))
    implementation(project(":test-common"))
    implementation(platform(libs.opentelemetry.platform.alpha))
    implementation(libs.opentelemetry.instrumentation.annotations)

    androidTestImplementation(libs.assertj.core)
}
