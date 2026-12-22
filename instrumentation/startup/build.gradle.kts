plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
    id("otel.android.telemetry-docs")
}

description = "OpenTelemetry Android startup instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.startup"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing

    implementation(project(":agent-api"))
    implementation(project(":agent-api-ktx"))
    implementation(project(":core"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":services"))
    implementation(project(":session"))
    implementation(project(":semconv"))
    implementation(libs.androidx.core)
    implementation(libs.opentelemetry.sdk)
    implementation(libs.opentelemetry.instrumentation.api)
    testImplementation(project(":test-common"))
    testImplementation(libs.opentelemetry.kotlin.compat)
}

telemetryDocs {
    scopeNames("otel.initialization.events")
}
