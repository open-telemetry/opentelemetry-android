# Trace methods with `@WithSpan`

Status: development

Apply the Byte Buddy plugin to the Android module containing the annotated methods.
Use the same OpenTelemetry Android version for both artifacts.

```kotlin
plugins {
    id("net.bytebuddy.byte-buddy-gradle-plugin")
}

dependencies {
    implementation("io.opentelemetry.android.instrumentation:annotations-library:<version>")
    implementation("io.opentelemetry.instrumentation:opentelemetry-instrumentation-annotations:2.34.0")
    byteBuddy("io.opentelemetry.android.instrumentation:annotations-agent:<version>")
}
```

After SDK initialization, each call to a woven Java or Kotlin method creates a span
that stays current until the method returns or throws. For example:

```kotlin
import io.opentelemetry.instrumentation.annotations.WithSpan

class Cache {
    @WithSpan
    fun read(key: String): String? = entries[key]

    private val entries = mutableMapOf<String, String>()
}
```

The default span name is `Cache.read`. Use `@WithSpan("cache.lookup")` to override it.
The default kind is `INTERNAL`. Set `inheritContext = false` to start a new trace.
Exceptions are recorded on the span and propagate to the caller.

Only local methods are woven. Constructors, Kotlin suspend functions, and methods in
dependencies are excluded. For asynchronous return types the span ends on return,
before the asynchronous work necessarily completes. Parameter annotations are ignored.
To suppress this instrumentation, use the name `annotations`.
