plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
    id("otel.android.telemetry-docs")
}

description = "OpenTelemetry Android ANR instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.anr"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":agent-api-ktx"))
    implementation(project(":services"))
    implementation(project(":instrumentation:common-api"))
    implementation(project(":common"))
    implementation(project(":semconv"))
    implementation(libs.androidx.core)
    implementation(libs.opentelemetry.semconv.kotlin)
    implementation(libs.opentelemetry.sdk)
    implementation(libs.opentelemetry.instrumentation.api)
    testImplementation(project(":test-common"))
}

telemetryDocs {
    scopeNames("io.opentelemetry.anr")
}
