plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    google()
    gradlePluginPortal()
}

dependencies {
    implementation(libs.android.plugin)
    implementation(libs.spotless.plugin)
    implementation(libs.errorprone.plugin)
    implementation(libs.nullaway.plugin)
    implementation(libs.animalsniffer.plugin)
    implementation(libs.kotlin.plugin)
    implementation(libs.kotlin.compose.plugin)
    implementation(libs.detekt.plugin)
    implementation(libs.binary.compat.validator)
    implementation(libs.ksp.plugin)
    implementation(libs.kover.plugin)
    testImplementation(gradleTestKit())
    testImplementation(libs.assertj.core)
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("junitVersion", libs.versions.junit.get())
}
