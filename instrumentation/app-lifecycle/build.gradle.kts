plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry Android app lifecycle instrumentation"

android {
    kotlin {
        compilerOptions {
            optIn.add("io.opentelemetry.kotlin.ExperimentalApi")
        }
    }

    namespace = "io.opentelemetry.android.instrumentation.applifecycle"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(platform(libs.opentelemetry.platform.alpha)) // Required for sonatype publishing
    implementation(project(":agent-api"))
    implementation(project(":agent-api-ktx"))
    implementation(project(":common"))
    implementation(project(":instrumentation:android-instrumentation"))
    implementation(project(":session"))
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.opentelemetry.semconv.kotlin)
    testImplementation(libs.opentelemetry.kotlin.compat)
}
