# App Lifecycle Instrumentation

Status: development

Emits an event when the app's process becomes visible or stops being visible.

## Telemetry

This instrumentation produces the following telemetry, with an instrumentation
scope of `io.opentelemetry.app_lifecycle`.

### App lifecycle

* Type: Event
* Name: `device.app.lifecycle`
* Description: The app's starting state when the instrumentation is installed, then one event per
  change. A repeated state sends nothing. The event has no body.
* Attributes:
  * `android.app.state`:
    * `created`: no activity of the app has been visible yet in this process. Only the first event.
      This relies on initializing the agent in `Application.onCreate`, as its README asks: an
      initialization later, while the app is hidden, also starts at `created`.
    * `foreground`: the first activity started.
    * `background`: the last started activity stopped.

The instrumentation counts started activities itself rather than using `ProcessLifecycleOwner`,
which delays its stop by about 700 ms and drops a stop and restart within that delay. A quick trip
away and back therefore sends `background`, then `foreground`. Configuration changes such as
rotation don't send events. A visible but unfocused app, for example behind a permission dialog,
stays `foreground`.

Each event's timestamp is the time the change was observed, and is at least 1 ms after the
previous event, so events in the same millisecond keep their order.

### Installing later or on another thread

Initialize the agent on the main thread, as its default session setup requires. If this
instrumentation is installed on another thread, for example with a custom session provider, the
install is completed on the main thread, so no activity change is missed meanwhile. The first
activity has often started by then, so the first event is `foreground` even when the install began in
`Application.onCreate`.

If an activity is already started, the instrumentation can't know how many are. It then sends the
first `background` once `ProcessLifecycleOwner` reports the process stopped, up to about 700 ms
later, dated when the last activity stopped. A quick trip away and back before that first
`background` sends nothing. Later changes are sent as they happen.

Only the starting state and `foreground` may start a new session. With the agent's session manager,
`background` carries the current session's `session.id` and is dropped if that session has expired.
With `includeSessionId = false`, `background` is always sent, without a `session.id`.

A custom `sessionProvider` keeps `background` passive only if it also implements
`PassiveSessionProvider`. Otherwise `background` is sent without a `session.id`, and the agent's
session appender sets one from `getSessionId()`, which may start or rotate a session.

## Installation

This instrumentation comes with the [android agent](../../android-agent) out of the box. Without the
agent, add:

```kotlin
implementation("io.opentelemetry.android.instrumentation:app-lifecycle:LATEST_VERSION")
```
