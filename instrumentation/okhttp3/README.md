# Android Instrumentation for OkHttp version 3.0 and higher

Status: development

The OpenTelemetry OkHttp instrumentation for Android instruments client-side requests
made via OkHttp (version 3.0 +) [okhttp3](https://lysine.dev/okhttp/). It adds distributed tracing context,
creates client HTTP spans, and records request/response metadata.

## Telemetry

This instrumentation produces HTTP client spans using the OpenTelemetry [HTTP semantic
conventions](https://opentelemetry.io/docs/specs/semconv/http/http-spans/). The span name is created via the HTTP span name extractor and attributes
are provided by the OkHttp attributes getter.

### HTTP client span

* Type: Span
* Name: Determined by the HTTP span name extractor (typically `HTTP {method}` or derived from the URL)
* Description: Client-side HTTP request
* Common attributes (following OpenTelemetry HTTP semantic conventions):
  * `http.request.method` — request method (GET, POST, etc.)
  * `url.full` — full request URL
  * `http.response.status_code` — response status code
  * `network.protocol.version` — protocol version (e.g. `1.1`, `2` for HTTP/2)
  * `server.address` — logical server host
  * `server.port` — logical server port
  * `network.peer.address` / `network.peer.port` — connection endpoint, when available
  * Captured request/response headers per configuration (`http.request.header.<name>` / `http.response.header.<name>`)

If a request fails, the span is ended and the error is recorded.

## Quickstart

### Add these dependencies to your project

Replace `BYTEBUDDY_VERSION` with the [latest
release](https://central.sonatype.com/artifact/net.bytebuddy/byte-buddy-gradle-plugin/versions).

#### Byte buddy compilation plugin

This plugin leverages
Android's [Transform API](https://developer.android.com/reference/tools/gradle-api/current/com/android/build/api/variant/ScopedArtifactsOperation#toTransform(com.android.build.api.artifact.ScopedArtifact,kotlin.Function1,kotlin.Function1,kotlin.Function1))
to instrument bytecode at compile time. You can find more info on
its [repo page](https://github.com/raphw/byte-buddy/tree/master/byte-buddy-gradle-plugin/android-plugin).

```groovy
plugins {
    id 'net.bytebuddy.byte-buddy-gradle-plugin' version 'BYTEBUDDY_VERSION'
}
```

#### Project dependencies

```kotlin
implementation("io.opentelemetry.android.instrumentation:okhttp3-library:1.9.0-alpha")
byteBuddy("io.opentelemetry.android.instrumentation:okhttp3-agent:1.9.0-alpha")
```

After adding the plugin and the dependencies to your project, your OkHttp requests will be traced
automatically.

### Configuration

To configure automatic instrumentation, get the
[OkHttpInstrumentation](library/src/main/java/io/opentelemetry/instrumentation/library/okhttp/OkHttpInstrumentation.kt)
instance from the RUM builder's instrumentation loader. Apply your settings before calling
`build()` on the same builder.

```java
import io.opentelemetry.android.OpenTelemetryRum;
import io.opentelemetry.android.OpenTelemetryRumBuilder;
import io.opentelemetry.android.RumBuilder;
import io.opentelemetry.instrumentation.library.okhttp.OkHttpInstrumentation;
import java.util.Collections;

OpenTelemetryRumBuilder builder = RumBuilder.builder(context);
OkHttpInstrumentation instrumentation =
    builder.getInstrumentationLoader().getByType(OkHttpInstrumentation.class);
if (instrumentation != null) {
    instrumentation.setCapturedRequestHeaders(Collections.singletonList("Accept"));
}
OpenTelemetryRum rum = builder.build();
```

If you use `OpenTelemetryRumInitializer`, see
[service-loaded configuration](../../docs/WRITING_INSTRUMENTATION.md#service-loaded-configuration).
