plugins {
    id("otel.android-library-conventions")
}

description = "OpenTelemetry Android common test utils"

android {
    namespace = "io.opentelemetry.android.test.common"

    packaging {
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
}

dependencies {
    implementation(project(":core"))
    api(project(":agent-api"))
    api(libs.opentelemetry.sdk)
    api(libs.opentelemetry.sdk.testing)
    api(libs.opentelemetry.kotlin.api)
    implementation(libs.opentelemetry.kotlin.compat)
    api(libs.assertj.core)
    implementation(libs.androidx.core)
    implementation(libs.androidx.junit)
    implementation(libs.kotlinx.serialization.json)
    // Needed to compile OtelGlobalConfigProvider; consumers already provide Robolectric at test runtime.
    compileOnly(libs.robolectric)
    compileOnly(libs.junit.jupiter.api)
    testImplementation(libs.robolectric)
}
