import io.opentelemetry.android.instrumentation.MergeTelemetryDocsTask
import io.opentelemetry.android.instrumentation.TelemetryDocsConstants
import io.opentelemetry.android.instrumentation.TelemetryDocsExtension
import io.opentelemetry.android.instrumentation.telemetryDocsModule

val registry =
    configurations.detachedConfiguration(
        dependencies.project(mapOf("path" to ":semconv", "configuration" to "telemetryRegistry")),
    )
val resolvedRegistry = layout.file(registry.elements.map { it.single().asFile })
val mergeAll =
    tasks.register("mergeAllTelemetryDocs") {
        group = "documentation"
        description = "Merge captured telemetry documentation for all opted-in instrumentations."
    }
val rootTasks = tasks
val rootConfigurations = configurations
val rootDependencies = dependencies
val instrumentationDirectory = layout.projectDirectory.dir("instrumentation").asFile
subprojects {
    val instrumentationProject = this
    pluginManager.withPlugin("otel.android.telemetry-docs") {
        val module = telemetryDocsModule(instrumentationDirectory, projectDir)
        val observations =
            rootConfigurations.detachedConfiguration(
                rootDependencies.project(
                    mapOf(
                        "path" to path,
                        "configuration" to TelemetryDocsConstants.OBSERVATIONS,
                    ),
                ),
            )
        val merge =
            if (module.taskName in rootTasks.names) {
                rootTasks.named<MergeTelemetryDocsTask>(module.taskName)
            } else {
                rootTasks
                    .register<MergeTelemetryDocsTask>(module.taskName) {
                        group = "documentation"
                        moduleName.set(module.name)
                        resolvedRegistryFile.set(resolvedRegistry)
                        outputFile.set(module.directory.resolve("telemetry.yaml"))
                    }.also { mergeAll.configure { dependsOn(it) } }
            }
        val extension = instrumentationProject.extensions.getByType<TelemetryDocsExtension>()
        merge.configure {
            mustRunAfter(instrumentationProject.tasks.withType<Test>())
            mustRunAfter(instrumentationProject.tasks.matching { it.name.startsWith("connected") && it.name.endsWith("AndroidTest") })
            scopeNames.addAll(extension.scopeNames)
            observationFiles.from(observations.asFileTree.matching { include("**/*.telemetry.json") })
        }
    }
}
