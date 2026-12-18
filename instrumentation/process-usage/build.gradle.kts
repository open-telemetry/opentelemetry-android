plugins {
    id("otel.android-library-conventions")
}

description = "OpenTelemetry Android app memory instrumentation"

android {
    namespace = "io.opentelemetry.android.instrumentation.processusage"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    testImplementation(project(":test-common"))
}
