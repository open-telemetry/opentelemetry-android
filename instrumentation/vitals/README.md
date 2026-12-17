# App CPU and memory

This incubating instrumentation adds process CPU and resident memory readings to spans and logs.
It is off by default. In the Android agent, annotate the function that initializes the SDK
with `@OptIn(Incubating::class)` and enable vitals in the initializer.

```kotlin
import android.content.Context
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer
import kotlin.time.Duration.Companion.seconds

@OptIn(Incubating::class)
fun initializeTelemetry(context: Context) {
    OpenTelemetryRumInitializer.initialize(context) {
        instrumentations {
            vitals {
                enabled(true) // stamps spans and logs
                periodicEvents(true) // optional, off by default
                periodicEventInterval(30.seconds) // default
            }
        }
    }
}
```

Use `stampTelemetry(false)` for periodic events alone. The minimum interval is one second.

### Manual setup without the Android agent

Adding the module alone leaves stamping off. With an `OpenTelemetryRumBuilder`, register both
processors before calling `build()`. Use one instance so they share readings and the SDK
can stop the background worker on shutdown. Create a fresh instance for each SDK you build.

```kotlin
val vitals = VitalsInstrumentation()
builder.addInstrumentation(
    vitals,
    spanProcessor = vitals.createSpanProcessor(),
    logRecordProcessor = vitals.createLogRecordProcessor(),
)
```

## Readings

| Attribute | Meaning |
| --- | --- |
| `process.cpu.utilization` | Used time divided by available time, from 0 to 1 |
| `process.cpu.used_time` | Process user and system CPU seconds in the window, from `Process.getElapsedCpuTime()` |
| `process.cpu.available_time` | Elapsed seconds including sleep, times `Runtime.availableProcessors()` at the window end |
| `process.memory.usage` | Resident set size in bytes, from `VmRSS` in `/proc/self/status` |
| `process.cpu.count` | Processor count on each periodic event that carries a CPU reading |
| `process.memory.basis` | `rss` on each periodic event that carries a memory reading |

The [development conventions](../../semconv/model/android/vitals.yaml) define these attributes.

CPU utilization reflects the entire app process. One busy core out of eight gives a utilization
of 0.125. A slow span can have low CPU utilization if it spends most of its time waiting.
The reading cannot tell how much CPU the span itself used.

Compare memory readings only when they use the same basis.

### Stamping

A span gets the latest readings at start and a log at emission. Readings are reused for one
second. CPU covers the time since the previous sample and is omitted during the first second
and after gaps over a minute. The main thread uses a cached memory reading up to a minute old
and requests a refresh in the background. Other threads read memory at most once per second.
While a refresh is in progress, they can also reuse the last reading for up to a minute.

Native crash reports replayed on the next launch skip stamping because they describe an earlier process.
Missing readings are omitted. Existing attributes are preserved. If any CPU attribute is
already present, the processor skips the whole CPU group to keep the measurement consistent.

### Periodic events

While an activity is visible, the `io.opentelemetry.vitals` logger emits an INFO `app.vitals`
event at the end of each independent window. It carries CPU for that window and memory at its
end. A separate memory reading two seconds after becoming visible or installing in a visible
app covers short visits.

Hiding the app discards the window and any pending memory reading. Screen rotation alone
keeps the window open. A window delayed beyond twice the interval carries only memory.
An event with no readings is skipped. Global attributes still apply, except for the six CPU
and memory keys above. Only the sample supplies those values, even when a reading is missing.

After late installation, closing an activity can discard a window even if another remains visible.
Sampling resumes after about a second if the app stays visible.

With session IDs enabled, the event uses the session active at the window end or initial memory
reading. It never starts or extends a session. It omits the ID after expiry and with providers that only support
`getSessionId()`.
