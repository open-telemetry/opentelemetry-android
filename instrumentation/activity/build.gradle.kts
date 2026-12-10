plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android activity instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.activity"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    implementation(project(":instrumentation:common-api"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":services"))
    implementation(project(":visible-screen"))
    implementation(project(":session"))
    implementation(project(":common"))
    implementation(project(":semconv"))
    implementation(libs.opentelemetry.sdk)
    implementation(libs.androidx.core)
    implementation(libs.opentelemetry.semconv.kotlin)
    implementation(libs.opentelemetry.instrumentation.api)
    testImplementation(libs.robolectric)
}
