
# ANR (Application Not Responding) Instrumentation

Status: development

This instrumentation watches for main-thread stalls while the app is in the
foreground. The watchdog waits one second before the first check and one second
after each check finishes. Each check posts a callback to the main thread and
waits up to one second for it to run. Five consecutive timeouts trigger a
`device.anr` event with the main thread's stack trace. If the first five checks
time out, the event occurs about ten seconds after the watchdog starts.

The watchdog does not check whether user input is waiting to be handled. It can
report a stall even when Android does not report a
[system ANR](https://developer.android.com/topic/performance/anrs/diagnose-and-fix-anrs).

## Telemetry

This instrumentation produces the following telemetry:

### ANR

* Type: Event
* Name: `device.anr`
* Description: The watchdog recorded a main-thread stall.
* Attributes:
  * `exception.stacktrace`: The main thread's call stack as a string when the stall was recorded.
    ([see semconv here](https://github.com/open-telemetry/semantic-conventions/blob/0b3babde7ff9f74b03a1a49adcdb319354d47d85/docs/attributes-registry/exception.md#exception-stacktrace))
  * `thread.id`: The main thread's Java thread ID.
  * `thread.name`: The main thread's name.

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
