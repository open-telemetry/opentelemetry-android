plugins {
    id("otel.android-library-conventions")
    id("otel.publish-conventions")
}

description = "OpenTelemetry android visible screen tracking"

android {
    namespace = "io.opentelemetry.android.internal.services.visiblescreen"
}

dependencies {
    implementation(project(":services"))

    implementation(libs.androidx.navigation.runtime.ktx)
    implementation(libs.androidx.fragment)

    testImplementation(libs.androidx.navigation.fragment)
}
