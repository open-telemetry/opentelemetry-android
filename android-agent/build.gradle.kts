plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

android {
    namespace = "io.opentelemetry.android.agent"

    defaultConfig {
        // The OTLP exporter brings in OkHttp 5.5, which requires consumers to compile against this.
        aarMetadata {
            minCompileSdk =
                libs.versions.minSupportedCompileSdk
                    .get()
                    .toInt()
        }
    }
}

dependencies {
    api(project(":agent-api"))
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing

    implementation(project(":core"))
    implementation(project(":semconv"))
    implementation(project(":session"))
    implementation(project(":services"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":instrumentation:common-api"))
    implementation(libs.opentelemetry.exporter.otlp)
    implementation(libs.opentelemetry.processors)
    implementation(libs.opentelemetry.semconv.kotlin)

    // Default instrumentations:
    implementation(project(":instrumentation:activity"))
    implementation(project(":instrumentation:anr"))
    implementation(project(":instrumentation:app-lifecycle"))
    implementation(project(":instrumentation:crash"))
    implementation(project(":instrumentation:fragment"))
    implementation(project(":instrumentation:network"))
    implementation(project(":instrumentation:slowrendering"))
    implementation(project(":instrumentation:startup"))
    implementation(project(":instrumentation:sessions"))
    implementation(project(":instrumentation:screen-orientation"))

    testImplementation(libs.opentelemetry.semconv.kotlin)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.rules)
    testImplementation(libs.androidx.test.runner)
    testImplementation(libs.androidx.junit.ktx)
    testImplementation(libs.opentelemetry.proto)
    testImplementation(libs.protobuf.kotlin)
}

extra["pomName"] = "OpenTelemetry Android Agent"
description =
    "A library that contains all the commonly needed instrumentation for Android apps in a " +
    "convenient way with minimum configuration needed."
