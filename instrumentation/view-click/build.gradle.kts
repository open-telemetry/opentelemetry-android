plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
    id("otel.android.telemetry-docs")
}

description = "OpenTelemetry Android View click library instrumentation"

android {
    kotlin {
        compilerOptions {
            optIn.add("io.opentelemetry.kotlin.ExperimentalApi")
        }
    }

    namespace = "io.opentelemetry.android.instrumentation.view.click"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    implementation(project(":services"))
    implementation(project(":common"))
    implementation(project(":agent-api"))
    implementation(project(":agent-api-ktx"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":semconv"))
    implementation(project(":instrumentation:common-api"))

    implementation(libs.opentelemetry.instrumentation.apiSemconv)
    implementation(libs.opentelemetry.semconv.kotlin)
    implementation(libs.opentelemetry.kotlin.compat)

    testImplementation(project(":test-common"))
    testImplementation(project(":session"))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}

telemetryDocs {
    scopeNames("io.opentelemetry.android.instrumentation.view.click")
}
