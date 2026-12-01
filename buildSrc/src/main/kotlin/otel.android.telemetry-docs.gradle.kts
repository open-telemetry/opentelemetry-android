import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import io.opentelemetry.android.instrumentation.TelemetryDocsCapture
import io.opentelemetry.android.instrumentation.TelemetryDocsConstants
import io.opentelemetry.android.instrumentation.TelemetryDocsExtension

extensions.create<TelemetryDocsExtension>("telemetryDocs").scopeNames.convention(emptyList())

val collecting = providers.gradleProperty(TelemetryDocsConstants.COLLECT_PROPERTY).map(String::toBoolean).getOrElse(false)
if (collecting) {
    tasks.withType<Test>().configureEach {
        val capture = objects.newInstance<TelemetryDocsCapture>()
        capture.outputDirectory.set(layout.buildDirectory.dir("${TelemetryDocsConstants.UNIT_OUTPUT}/$name"))
        jvmArgumentProviders.add(capture)
        doFirst(capture)
    }
    pluginManager.withPlugin("com.android.application") {
        extensions.configure<ApplicationAndroidComponentsExtension> {
            onVariants { variant ->
                variant.androidTest?.instrumentationRunnerArguments?.put(TelemetryDocsConstants.COLLECT_PROPERTY, "true")
            }
        }
    }
}

configurations.consumable(TelemetryDocsConstants.OBSERVATIONS) {
    outgoing.artifact(layout.buildDirectory.dir(TelemetryDocsConstants.UNIT_OUTPUT))
    outgoing.artifact(layout.buildDirectory.dir(TelemetryDocsConstants.ANDROID_OUTPUT))
}
