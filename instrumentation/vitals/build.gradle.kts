plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android app CPU and memory instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.vitals"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    api(libs.opentelemetry.sdk)
    api(project(":instrumentation:android-instrumentation"))
    implementation(project(":agent-api"))
    implementation(project(":semconv"))
    implementation(project(":services"))
    implementation(libs.androidx.lifecycle.process)
    testImplementation(project(":test-common"))
    testImplementation(libs.robolectric)
}
