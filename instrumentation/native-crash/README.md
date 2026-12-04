# Native Crash Instrumentation

Status: development

The native crash instrumentation records fatal native signals and replays the persisted crash as an
`app.crash` event when the application next starts.

Each process launch has its own directory containing a crash marker and a context snapshot maintained
while the app is running. The signal handler records `SIGILL`, `SIGTRAP`, `SIGABRT`, `SIGBUS`, `SIGFPE`,
`SIGSEGV`, and `SIGSYS`, then restores the previous action for that signal and re-delivers it
through the kernel. This preserves the previous handler's signal mask, flags, and available fault
details without changing registrations for the other signals. Signals that were already ignored
remain ignored.

## Persisted marker format

The native handler writes the marker as UTF-8 text with a trailing newline:

```properties
signal.number=<positive integer>
timestamp.epoch_nanos=<positive integer>
session.id=<escaped session ID>
```

The marker captures the most recent session ID delivered to the instrumentation. Replay uses
that ID even if the background context write did not finish. A marker from an older release has
no session field and still uses its launch's saved context. A new marker's empty field means
the session was unknown; replay must not substitute the old or restarting session. Custom IDs
are escaped as Java properties. If the encoded property exceeds 4096 bytes, it is left empty.

If capture is already running when the SDK restarts in the same process, switching to the new SDK's
session does not wait for pending file writes. The new SDK reads its session provider on the calling
thread during this handoff. Late notifications from the previous SDK are ignored.
Between shutdown and the next install, the handler records an unknown session.

The versioned binary format used for native frame recovery is documented in
[`SNAPSHOT_FORMAT.md`](SNAPSHOT_FORMAT.md). Runtime snapshot capture remains follow-up work.

## Telemetry

The replayed event uses the original crash timestamp and includes:

* `exception.type`
* `exception.message`
* `exception.stacktrace`, when a matching snapshot contains recoverable frames
* `session.id` from the crash marker (empty if unknown); older markers use the saved context when available
* `service.version`, when available
* `os.name`
* `os.version`

The app and OS fields are read from that launch's persisted crash-time context, so the replayed event
describes the process that crashed. The current launch writes to a separate directory.

## Installation

Building the native library requires CMake 3.22.1 or newer.

Add the instrumentation dependency:

```kotlin
implementation("io.opentelemetry.android.instrumentation:native-crash:1.9.0-alpha")
```

The module is discovered and installed automatically when it is present on the runtime classpath.
It persists the current process context and enables capture before replaying older launches on a
separate background executor. Session-context updates do not wait for replay. The legacy flat files
are replayed in place; they are never moved or overwritten by new capture.

At most eight previous launch directories are replayed per startup, newest first. Older directories
are pruned, so prolonged crash loops can discard the oldest pending reports. An I/O failure can leave
files for a later cleanup attempt. The active directory is never replayed or pruned.

## Limitations

Native stack capture is not included. Recovery only consumes a snapshot written by a compatible
future signal handler. Symbol upload and symbolication are downstream concerns.

On a new process launch, crashes before the native signal handler is installed are not recorded.

Recovery records a process-durable delivery claim before handing the event to OpenTelemetry. A
claimed crash is never emitted again, so replay is at most once and the event may be lost if the
process exits before export. Marker, snapshot, and cleanup failures are retried on later launches,
up to three failed attempts per phase and 24 hours from the first attempt. Alternating read failures
retain both counts; cleanup has its own budget. Pending recovery uses the old
launch's directory and does not disable capture for the current launch.

Unreadable recovery state is left untouched rather than guessing whether the crash was already
claimed. This does not use the attempt or age limits, but old directories are still subject to the
launch retention limit. Other reports can replay and new crashes can be captured independently.
Malformed recovery state, including an unknown format version, is discarded with the pending crash
because its delivery status cannot be proven.

This layout supports one instrumented app process. Separate directories do not provide coordination
between concurrently running app processes.
