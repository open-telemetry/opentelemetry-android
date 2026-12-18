plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
    id("otel.android.telemetry-docs")
}

description = "OpenTelemetry Android Thermal Status instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.thermal"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":agent-api"))
    implementation(project(":agent-api-ktx"))
    implementation(project(":semconv"))
    testImplementation(project(":test-common"))
    testImplementation(libs.robolectric)
}

telemetryDocs {
    scopeNames("io.opentelemetry.thermal")
}
