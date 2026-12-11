plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android fragment instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.fragment"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    implementation(project(":agent-api"))
    implementation(project(":instrumentation:common-api"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":services"))
    implementation(project(":visible-screen"))
    implementation(project(":semconv"))
    implementation(libs.androidx.core)
    api(libs.androidx.navigation.fragment)
    implementation(libs.opentelemetry.semconv.kotlin)
    implementation(libs.opentelemetry.sdk)
    implementation(libs.opentelemetry.instrumentation.api)
}
