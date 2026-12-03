# Telemetry schema

Each opted-in instrumentation module has a generated `telemetry.yaml` describing telemetry
observed in its tests. The root `:mergeAllTelemetryDocs` task owns these files; regenerate
them from captured observations instead of editing them by hand.

Capture fresh observations and merge them in the same invocation. For example, to
regenerate the view-click file:

```shell
./gradlew :instrumentation:view-click:testDebugUnitTest -PcollectTelemetryDocs=true :mergeViewClickTelemetryDocs
```

Schema v1 contains:

| Field | Meaning |
| --- | --- |
| `schema_version` | File format version, currently `1`. |
| `module` | Instrumentation module name relative to `instrumentation/`, such as `view-click`. |
| `signals` | Observed signals, grouped by type, scope, and semantic convention group; events and logs also retain their name and spans their kind. |
| `type` | Signal type: `event`, `log`, or `span`. |
| `name` | Event or log name; may be empty for unnamed logs and is omitted on spans. |
| `span_kind` | Lowercase span kind, such as `client` or `internal`, on spans. |
| `scope` | Instrumentation scope name. |
| `registry_id` | Matching semantic convention group ID, or `unidentified` when classification is inconclusive. |
| `attributes` | Observed attribute names and types: `string`, `boolean`, `int`, `double`, their `[]` array forms, or `value`. |
| `registry` | Attribute provenance: `local` for the Android registry, `upstream` for upstream conventions, or `none` for an unregistered attribute. |

For example, this event entry comes from [view-click telemetry](../instrumentation/view-click/telemetry.yaml):

```yaml
schema_version: 1
module: "view-click"
signals:
  - type: event
    name: "app.screen.longpress"
    scope: "io.opentelemetry.android.instrumentation.view.click"
    registry_id: "event.app.screen.longpress"
    attributes:
      - name: "app.screen.coordinate.x"
        type: int
        registry: upstream
      - name: "app.screen.coordinate.y"
        type: int
        registry: upstream
      - name: "hw.pointer.type"
        type: string
        registry: local
```

A span entry uses `span_kind` and its classified group in place of a runtime span name:

```yaml
schema_version: 1
module: "example"
signals:
  - type: span
    span_kind: "client"
    scope: "example.instrumentation"
    registry_id: "unidentified"
    attributes:
      - name: "example.operation"
        type: string
        registry: none
```
