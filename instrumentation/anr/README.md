
# ANR (Application Not Responding) Instrumentation

Status: development

This instrumentation watches for main-thread stalls while the app is in the
foreground. It posts callbacks to the main thread and waits up to one second
for each response. After five consecutive timeouts, it records a `device.anr`
event with the main thread's stack trace.

Use these events to investigate main-thread stalls. Android reports system
[Application Not Responding (ANR) errors](https://developer.android.com/topic/performance/anrs/diagnose-and-fix-anrs)
under its own timeout rules.

## Telemetry

This instrumentation produces the following telemetry:

### ANR

* Type: Event
* Name: `device.anr`
* Description: The watchdog recorded a main-thread stall.
* Attributes:
  * `exception.stacktrace`: The main thread's call stack as a string when the stall was recorded.
    ([see semconv here](https://github.com/open-telemetry/semantic-conventions/blob/0b3babde7ff9f74b03a1a49adcdb319354d47d85/docs/attributes-registry/exception.md#exception-stacktrace))

Note: This instrumentation supports additional user-configurable `AttributeExtractors` that
may set additional attributes from the given `StackTraceElement[]`.

## Installation

This instrumentation comes with the [android agent](../../android-agent) out of the box, so
if you depend on it, you don't need to do anything else to install this instrumentation.
However, if you don't use the agent but instead depend on [core](../../core) directly, you can
manually install this instrumentation by following the steps below.

### Adding dependencies

```kotlin
implementation("io.opentelemetry.android.instrumentation:anr:1.9.0-alpha")
```
