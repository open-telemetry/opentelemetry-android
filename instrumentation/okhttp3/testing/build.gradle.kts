plugins {
    id("otel.android-app-conventions")
    id("otel.android.telemetry-docs")
    id("net.bytebuddy.byte-buddy-gradle-plugin")
}

android.namespace = "io.opentelemetry.android.okhttp3"

dependencies {
    byteBuddy(project(":instrumentation:okhttp3:agent"))
    implementation(project(":instrumentation:okhttp3:library"))
    implementation(libs.okhttp)
    implementation(libs.opentelemetry.exporter.otlp)
    androidTestImplementation(libs.okhttp.mockwebserver)
    implementation(project(":test-common"))
}

telemetryDocs {
    scopeNames("io.opentelemetry.okhttp-3.0")
}
