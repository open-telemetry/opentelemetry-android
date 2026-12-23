# OpenTelemetry Android Changelog

## Unreleased

### 📣 Migration notes

- The minimum supported Android API level is now 24, up from 23, matching the default `minSdk`
  of AndroidX libraries. See [UPGRADING.md](UPGRADING.md).
- The minimum supported Kotlin version is now 2.2, up from 2.1. Published modules are compiled
  with Kotlin API and language version 2.2 and depend on `kotlin-stdlib` 2.2.0. The
  `coroutines-library` minimum stays at 2.3. See [UPGRADING.md](UPGRADING.md).

### 📈 Enhancements

- Add `grpcExport {}` to configure OTLP export over gRPC for traces, logs, and metrics, with
  per-signal endpoints, dynamic headers, compression, and TLS. HTTP remains the default.
  ([#1507](https://github.com/open-telemetry/opentelemetry-android/issues/1507))

### 🛠️ Bug fixes

- Invalid HTTP collector URLs and conflicting TLS options are rejected during initialization instead
  of failing later during background exporter setup.
- Restarting the SDK no longer lets callbacks from the previous SDK overwrite the saved native
  crash session.

## Version 1.9.0 (2026-11-19)

### 📣 Migration notes

- The documented minimum supported versions did not build and have been corrected: Kotlin 2.1
  (2.3 with `coroutines-library`), AGP 8.12.0, Gradle 8.13, `compileSdk` 37 and JDK 17 at build
  time. They are now verified on every pull request. `androidx.core` goes back to 1.18.0, so AGP 8
  works again; 1.7.0 to 1.8.1 required AGP 9.1.
  ([#2077](https://github.com/open-telemetry/opentelemetry-android/pull/2077),
  [#1526](https://github.com/open-telemetry/opentelemetry-android/issues/1526))

- Published modules now declare a `minCompileSdk` of 36 in their AAR metadata, up from 34.
  `android-agent` and `okhttp3-agent` declare 37, which OkHttp 5.5 already required of their
  consumers.
  ([#2077](https://github.com/open-telemetry/opentelemetry-android/pull/2077))

### 🛠️ Bug fixes

- An exception thrown by a network attributes extractor (for example a custom one) no longer
  escapes into the connectivity callback. The network change event is still emitted with the
  attributes from the other extractors.

- An exception thrown while tracing an activity lifecycle callback no longer escapes into the
  host app's lifecycle dispatch on the main thread.
  ([#2233](https://github.com/open-telemetry/opentelemetry-android/issues/2233))

- An exception thrown while generating a view or Compose click event no longer escapes into the
  host app's touch dispatch. The touch event is still passed on to the app's window callback.
  ([#2233](https://github.com/open-telemetry/opentelemetry-android/issues/2233))

- Exceptions thrown while emitting an ANR event (for example from a custom stack trace extractor)
  or while registering or removing slow rendering frame metrics listeners no longer escape into
  the host app or stop the periodic ANR polling.
  ([#2233](https://github.com/open-telemetry/opentelemetry-android/issues/2233))

- Network attributes now pick up `READ_PHONE_STATE` when the app is granted it after the SDK
  started, instead of after the next network change or app restart. The network subtype is
  reported, and the carrier switches to the API 28+ details, from a later span or log. The
  permission is checked when spans and logs are created: at most once per 3 seconds in the first
  30 seconds after startup, then at most once per 10 seconds. The carrier name can
  therefore change once during a session, and the network change instrumentation then emits a
  `network.change` event with the updated attributes.
  ([#1216](https://github.com/open-telemetry/opentelemetry-android/issues/1216))

- A failure while loading or running one instrumentation no longer prevents the SDK from
  starting. An instrumentation or configurator that cannot be loaded through `ServiceLoader`, an
  instrumentation that throws during `install()` or `uninstall()`, and an OTel-ready listener that
  throws are now logged as warnings, and the remaining ones still run.
  ([#2247](https://github.com/open-telemetry/opentelemetry-android/pull/2247),
  [#2244](https://github.com/open-telemetry/opentelemetry-android/pull/2244),
  [#2245](https://github.com/open-telemetry/opentelemetry-android/pull/2245),
  [#2236](https://github.com/open-telemetry/opentelemetry-android/issues/2236))

- Any exception while setting up disk buffering, such as a `SecurityException` from the cache
  directory, now falls back to exporting without disk buffering. Previously only an `IOException`
  did, and other exceptions left the exporters unset.
  ([#2246](https://github.com/open-telemetry/opentelemetry-android/pull/2246),
  [#2236](https://github.com/open-telemetry/opentelemetry-android/issues/2236))

- Disk buffering no longer initializes storage, exporters and readers for signals that are
  disabled in the configuration.
  ([#2221](https://github.com/open-telemetry/opentelemetry-android/issues/2221))

- The SDK no longer crashes at startup on devices where the connectivity service is unavailable,
  such as Android Automotive or headless devices.
  ([#2181](https://github.com/open-telemetry/opentelemetry-android/pull/2181))

- The HttpURLConnection instrumentation no longer throws a `ClassCastException` for non-HTTP
  connections such as `JarURLConnection`.
  ([#2241](https://github.com/open-telemetry/opentelemetry-android/issues/2241))

- Calling `install()` more than once, or `uninstall()` before `install()` or repeatedly, no
  longer duplicates callbacks, receivers or attribute extractors, or leaks them, in the activity
  lifecycle, ANR, crash, fragment, network change, power save mode and screen orientation
  instrumentations. The ANR instrumentation now creates its scheduler thread only when it is
  installed and shuts it down on `uninstall()`.
  ([#2208](https://github.com/open-telemetry/opentelemetry-android/issues/2208),
  [#2201](https://github.com/open-telemetry/opentelemetry-android/issues/2201),
  [#2192](https://github.com/open-telemetry/opentelemetry-android/issues/2192),
  [#2175](https://github.com/open-telemetry/opentelemetry-android/pull/2175),
  [#2182](https://github.com/open-telemetry/opentelemetry-android/pull/2182),
  [#2205](https://github.com/open-telemetry/opentelemetry-android/issues/2205),
  [#2174](https://github.com/open-telemetry/opentelemetry-android/pull/2174))

- The slow rendering instrumentation no longer keeps strong references to activities, which
  could prevent them from being garbage collected.
  ([#1192](https://github.com/open-telemetry/opentelemetry-android/issues/1192))

### 📈 Enhancements

- Add `shouldRecordWebsocketEventForHost { ... }` to the Android Agent's `httpTelemetry` DSL
  to filter OkHttp WebSocket events by host before network export. WebSocket events now include
  `server.address`. HTTP spans, metrics and trace context propagation are unchanged.
  ([#1686](https://github.com/open-telemetry/opentelemetry-android/issues/1686))

- Add `sessionProvider` to the `session { ... }` block of the Android Agent DSL to configure a
  custom `SessionProvider`.
  ([#2044](https://github.com/open-telemetry/opentelemetry-android/issues/2044))

- Add an incubating `startNewSession()` API to the Android agent to start a replacement session
  linked to the previous one. The name and the return value may change.
  ([#2141](https://github.com/open-telemetry/opentelemetry-android/pull/2141))

- The session ID and screen name attributes can now be disabled with `disableSessionId()` and
  `disableScreenAttributes()` in the Android Agent DSL, or `disableSessionId()` in
  `OtelRumConfig`. The session ID can also be turned off with `includeSessionId` in the
  `session { ... }` block.
  ([#1966](https://github.com/open-telemetry/opentelemetry-android/issues/1966))

- The OkHttp3, OkHttp3 WebSocket and view click instrumentations now support `uninstall()`.
  ([#2134](https://github.com/open-telemetry/opentelemetry-android/pull/2134),
  [#2135](https://github.com/open-telemetry/opentelemetry-android/pull/2135),
  [#2155](https://github.com/open-telemetry/opentelemetry-android/pull/2155),
  [#1128](https://github.com/open-telemetry/opentelemetry-android/issues/1128))

- Native crash recovery now stops after three failed attempts per read or cleanup phase, or after
  24 hours. An exhausted snapshot read falls back to the marker-only event, and an exhausted
  marker read abandons the report without emitting an event.
  ([#2121](https://github.com/open-telemetry/opentelemetry-android/pull/2121))

## Version 1.8.1 (2026-11-05)

### 🛠️ Bug fixes

- Fix a `NoSuchMethodError` crash in the slow rendering instrumentation on Android 8 - 11
  (API 26 - 30) when core library desugaring is not enabled. It called `Duration.toSeconds()`,
  which only exists from Android 12 (API 31).
  ([#2183](https://github.com/open-telemetry/opentelemetry-android/issues/2183))

- Prevent `Services` from retaining non-application contexts and reset its singleton on close so
  lifecycle tracking works after SDK reinitialization.
  ([#2188](https://github.com/open-telemetry/opentelemetry-android/pull/2188))

## Version 1.8.0 (2026-10-22)

### 📣 Migration notes

- SDK initialization events are now disabled by default. Call
  `enableSdkInitializationEvents()` to keep emitting them.
  ([#2109](https://github.com/open-telemetry/opentelemetry-android/pull/2109),
  [#2108](https://github.com/open-telemetry/opentelemetry-android/issues/2108))

- Session ID lookups no longer refresh background inactivity, so background telemetry no longer
  keeps a session alive. First lookup and expiry still create a session. User activity recording is
  internal and is not yet connected to user activity sources.
  ([#2078](https://github.com/open-telemetry/opentelemetry-android/pull/2078),
  [#2049](https://github.com/open-telemetry/opentelemetry-android/issues/2049))

- A reminder that non-stable instrumentation names are subject to change. In this
  release, java crash instrumentation has been renamed to `java-crash`. This aligns
  naming with `native-crash` while providing a clearer distinction.
  ([#2103](https://github.com/open-telemetry/opentelemetry-android/pull/2103))

### 🌟 New instrumentation

- Add OpenTelemetry context propagation to `CoroutineScope.launch` calls in application classes
  transformed by ByteBuddy. Other coroutine builders, including `async` and `withContext`, are
  not covered. See the [installation instructions](instrumentation/coroutines/README.md) for the
  required ByteBuddy setup.
  ([#1935](https://github.com/open-telemetry/opentelemetry-android/pull/1935))

### 📈 Enhancements

- Native crash state recovery now replays captured stack frames and uses validated, per-launch recovery
  state with at-most-once delivery claims.
  ([#2032](https://github.com/open-telemetry/opentelemetry-android/pull/2032),
  [#2050](https://github.com/open-telemetry/opentelemetry-android/pull/2050),
  [#2081](https://github.com/open-telemetry/opentelemetry-android/pull/2081),
  [#2091](https://github.com/open-telemetry/opentelemetry-android/pull/2091),
  [#2051](https://github.com/open-telemetry/opentelemetry-android/pull/2051),
  [#2052](https://github.com/open-telemetry/opentelemetry-android/pull/2052))

- Disk buffering is now configurable through the Android Agent DSL, including its export period, storage
  location, and maximum cache size.
  ([#2047](https://github.com/open-telemetry/opentelemetry-android/pull/2047))

- The Android Agent DSL can now replace or remove attributes in the default resource and customize
  or replace propagators.
  ([#2080](https://github.com/open-telemetry/opentelemetry-android/pull/2080),
  [#2083](https://github.com/open-telemetry/opentelemetry-android/pull/2083))

- Add dynamic export headers with `headerSupplier { ... }` in the Agent DSL. 
  Supplied values are refreshed for traces, logs, and metrics and take precedence
  over conflicting static values.
  ([#2101](https://github.com/open-telemetry/opentelemetry-android/pull/2101))

- The Android Agent DSL can filter HTTP client spans by host before export with
  `shouldRecordSpanForHost { ... }`. The predicate receives the lowercased host; all matching
  spans are recorded when no predicate is configured. This can help mitigate unwanted
  telemetry for 3rd-party analytics services. 
  ([#2074](https://github.com/open-telemetry/opentelemetry-android/pull/2074),
  [#1686](https://github.com/open-telemetry/opentelemetry-android/issues/1686))

- Session storage can be customized through the DSL, and storage can provide previous-session
  context to link a new session's start event to the prior session. The default storage remains
  in-memory.
  ([#2061](https://github.com/open-telemetry/opentelemetry-android/pull/2061),
  [#2126](https://github.com/open-telemetry/opentelemetry-android/pull/2126))

- Configure a trace sampler via Agent DSL, including samplers that use the final session
  provider.
  ([#2096](https://github.com/open-telemetry/opentelemetry-android/pull/2096))

- ANR, crash, Compose click, HttpURLConnection, and Android log instrumentations now support
  `uninstall()`.
  ([#2128](https://github.com/open-telemetry/opentelemetry-android/pull/2128),
  [#2129](https://github.com/open-telemetry/opentelemetry-android/pull/2129),
  [#2133](https://github.com/open-telemetry/opentelemetry-android/pull/2133),
  [#2137](https://github.com/open-telemetry/opentelemetry-android/pull/2137),
  [#2136](https://github.com/open-telemetry/opentelemetry-android/pull/2136))

- Add the optional `agent-api-ktx` module with the `OpenTelemetryRum.openTelemetryKotlin`
  extension for using the
  [`opentelemetry-kotlin`](https://github.com/open-telemetry/opentelemetry-kotlin)
  API with the agent's existing Java SDK instance. This is recommended only for
  early adopters and contributors. 
  ([#2062](https://github.com/open-telemetry/opentelemetry-android/pull/2062))

### Bug fixes

- Fix incorrect log message formatting.
  ([#2125](https://github.com/open-telemetry/opentelemetry-android/pull/2125))

### 🧰 Tooling

- Fix self-repository references in CI, document the Java 21 build requirement, and update
  Renovate settings.
  ([#2067](https://github.com/open-telemetry/opentelemetry-android/pull/2067),
  [#2079](https://github.com/open-telemetry/opentelemetry-android/pull/2079),
  [#2118](https://github.com/open-telemetry/opentelemetry-android/pull/2118))

## Version 1.7.0 (2026-09-04)

### 📣 Migration notes

- Network change events now use `network.connection.type` instead of the deprecated
  `network.status`. To keep emitting `network.status` while migrating, configure
  `semanticConventions { useLatestExperimental = false }`.
  ([#2014](https://github.com/open-telemetry/opentelemetry-android/pull/2014))

- The previous-screen attribute is now `app.screen.previous.name` instead of `last.screen.name`.
  To retain legacy semantic convention names while migrating, configure
  `semanticConventions { useLatestExperimental = false }`.
  ([#1991](https://github.com/open-telemetry/opentelemetry-android/pull/1991))

### 📈 Enhancements

- The Compose Navigation instrumentation, which shipped in 1.6.0 without emitting any telemetry,
  now records an `app.navigation.complete` event carrying the `app.navigation.destination.name`
  attribute whenever a navigation completes.
  ([#1964](https://github.com/open-telemetry/opentelemetry-android/pull/1964),
  [#1920](https://github.com/open-telemetry/opentelemetry-android/issues/1920))

- Add the `os.build_id` resource attribute, reporting the OS build identifier from `Build.ID`.
  ([#2019](https://github.com/open-telemetry/opentelemetry-android/pull/2019),
  [#1089](https://github.com/open-telemetry/opentelemetry-android/issues/1089))

- R8 can now optimize SDK initialization by replacing reflective service-loader instantiation with
  direct calls in release builds.
  ([#1958](https://github.com/open-telemetry/opentelemetry-android/pull/1958))

- Cache storage now initializes its cache directory lazily, avoiding repeated disk checks during
  startup.
  ([#2008](https://github.com/open-telemetry/opentelemetry-android/pull/2008))

### 🛠️ Bug fixes

- Flush telemetry on crash before delegating to the previous uncaught exception handler, so the
  process is not terminated before the flush completes.
  ([#2016](https://github.com/open-telemetry/opentelemetry-android/pull/2016),
  [#1997](https://github.com/open-telemetry/opentelemetry-android/issues/1997))

- Fix R8 failures caused by optional Error Prone annotations in minified applications.
  The minified emulator smoke test also validates SDK startup and OTLP/HTTP export.
  ([#1972](https://github.com/open-telemetry/opentelemetry-android/pull/1972))

- Preserve explicit session IDs on logs so recovered native crashes and session-end events remain
  associated with the session they describe.
  ([#1939](https://github.com/open-telemetry/opentelemetry-android/pull/1939))

- Network detection now tolerates unavailable Android system services instead of failing with an
  unsafe cast.
  ([#2003](https://github.com/open-telemetry/opentelemetry-android/pull/2003))

- Periodic tasks now use `Dispatchers.IO` by default.
  ([#2007](https://github.com/open-telemetry/opentelemetry-android/pull/2007))

### 🧰 Tooling

- Semantic convention event and attribute definitions are now imported from upstream and generated
  locally, replacing hard-coded literals in affected instrumentations. The weaver schema URL and
  upstream registry are also kept current.
  ([#1941](https://github.com/open-telemetry/opentelemetry-android/pull/1941),
  [#1945](https://github.com/open-telemetry/opentelemetry-android/pull/1945),
  [#1948](https://github.com/open-telemetry/opentelemetry-android/pull/1948),
  [#1949](https://github.com/open-telemetry/opentelemetry-android/pull/1949),
  [#1950](https://github.com/open-telemetry/opentelemetry-android/pull/1950),
  [#1951](https://github.com/open-telemetry/opentelemetry-android/pull/1951),
  [#1965](https://github.com/open-telemetry/opentelemetry-android/pull/1965))

- A nightly job now checks for upstream semantic convention updates.
  ([#1946](https://github.com/open-telemetry/opentelemetry-android/pull/1946),
  [#1962](https://github.com/open-telemetry/opentelemetry-android/pull/1962))

- Instrumented tests now run in pull request CI, with native-crash marker compatibility coverage
  and a host-side fake backend for minified smoke tests.
  ([#1944](https://github.com/open-telemetry/opentelemetry-android/pull/1944),
  [#1956](https://github.com/open-telemetry/opentelemetry-android/pull/1956),
  [#2021](https://github.com/open-telemetry/opentelemetry-android/pull/2021),
  [#2036](https://github.com/open-telemetry/opentelemetry-android/pull/2036))

- CodeQL and OSSF Scorecard now use the repository's current security workflows, with documented
  safe cache handling for CodeQL.
  ([#1917](https://github.com/open-telemetry/opentelemetry-android/pull/1917),
  [#1967](https://github.com/open-telemetry/opentelemetry-android/pull/1967),
  [#1973](https://github.com/open-telemetry/opentelemetry-android/pull/1973))

- Non-release builds now bypass Sonatype staging; SNAPSHOT publishing has been restored, and its
  usage is documented.
  ([#1969](https://github.com/open-telemetry/opentelemetry-android/pull/1969),
  [#1977](https://github.com/open-telemetry/opentelemetry-android/pull/1977))

- The demo app now uses Compose Navigation instrumentation for screen tracking and the current
  Compose BOM.
  ([#1979](https://github.com/open-telemetry/opentelemetry-android/pull/1979),
  [#1984](https://github.com/open-telemetry/opentelemetry-android/pull/1984))

## Version 1.6.0 (2026-07-28)

OpenTelemetry Android now has a [project roadmap](docs/ROADMAP.md) describing the project's
priorities and future direction.
([#1893](https://github.com/open-telemetry/opentelemetry-android/pull/1893))

### 🌟 New instrumentation

- Add opt-in native crash instrumentation that captures fatal native signals and reports a single
  `app.crash` event on the next app launch, preserving the crashed process's session, app, and OS
  context.
  ([#1887](https://github.com/open-telemetry/opentelemetry-android/pull/1887),
  [#1899](https://github.com/open-telemetry/opentelemetry-android/pull/1899))
- Add manual Jetpack Compose Navigation 2 instrumentation that resolves a screen name whenever the
  navigation destination changes. Note: this release emits no telemetry for those changes. An
  earlier version of this entry incorrectly stated that it emits an `app.screen.view` event; event
  emission was removed during review of the pull request and did not ship in 1.6.0.
  ([#1901](https://github.com/open-telemetry/opentelemetry-android/pull/1901))

### 📈 Enhancements

- Auto-discovered instrumentations can now be customized before installation with the new
  `InstrumentationConfigurator` API.
  ([#1783](https://github.com/open-telemetry/opentelemetry-android/pull/1783))
- The Android agent DSL now supports disabling automatic instrumentation discovery with
  `disableInstrumentationAutoDiscovery()`.
  ([#1903](https://github.com/open-telemetry/opentelemetry-android/pull/1903))
- `OtelAndroidClock` now prefers GNSS or network time when available, reducing timestamp drift
  caused by changes to the device wall clock.
  ([#1880](https://github.com/open-telemetry/opentelemetry-android/pull/1880))

### 🛠️ Bug fixes

- Session observers can now safely register another observer from within a session callback.
  ([#1902](https://github.com/open-telemetry/opentelemetry-android/pull/1902))

### 🧰 Tooling

- Semantic convention attribute and event sources are now generated from the federated Android
  registry, including support for enum and array attributes and the upstream `app.jank` event.
  ([#1828](https://github.com/open-telemetry/opentelemetry-android/pull/1828),
  [#1876](https://github.com/open-telemetry/opentelemetry-android/pull/1876),
  [#1882](https://github.com/open-telemetry/opentelemetry-android/pull/1882),
  [#1883](https://github.com/open-telemetry/opentelemetry-android/pull/1883),
  [#1888](https://github.com/open-telemetry/opentelemetry-android/pull/1888),
  [#1895](https://github.com/open-telemetry/opentelemetry-android/pull/1895),
  [#1898](https://github.com/open-telemetry/opentelemetry-android/pull/1898))
- Kotlin formatting is now standardized and enforced with Spotless across the project.
  ([#1854](https://github.com/open-telemetry/opentelemetry-android/pull/1854),
  [#1855](https://github.com/open-telemetry/opentelemetry-android/pull/1855),
  [#1856](https://github.com/open-telemetry/opentelemetry-android/pull/1856),
  [#1857](https://github.com/open-telemetry/opentelemetry-android/pull/1857),
  [#1858](https://github.com/open-telemetry/opentelemetry-android/pull/1858),
  [#1859](https://github.com/open-telemetry/opentelemetry-android/pull/1859),
  [#1860](https://github.com/open-telemetry/opentelemetry-android/pull/1860),
  [#1889](https://github.com/open-telemetry/opentelemetry-android/pull/1889))
- Temporarily disable CodeQL until it supports the project's Kotlin version.
  ([#1851](https://github.com/open-telemetry/opentelemetry-android/pull/1851))
- Update Lychee and restore automated dependency updates for it.
  ([#1872](https://github.com/open-telemetry/opentelemetry-android/pull/1872))
- Harden workflows that use protected secrets and GitHub App tokens.
  ([#1870](https://github.com/open-telemetry/opentelemetry-android/pull/1870),
  [#1897](https://github.com/open-telemetry/opentelemetry-android/pull/1897))
- Add shared Zizmor security scanning and resolve its existing workflow findings.
  ([#1900](https://github.com/open-telemetry/opentelemetry-android/pull/1900))

## Version 1.5.1 (2026-07-06)

This version v1.5.1 is a patch release. 

It contains a single fix to a v1.5.0 which to address an accidental dependency. 
This dependency could, in some cases, cause network instrumentation to be installed 
without the developer intending to do so. ([#1847](https://github.com/open-telemetry/opentelemetry-android/pull/1847))   

### 📈 Enhancements

- Disk buffering now lets you configure how often buffered signals are read from disk and
  exported, via `DiskBufferingConfig.exportPeriodMillis` (defaults to 10 seconds).
  ([#1834](https://github.com/open-telemetry/opentelemetry-android/pull/1834))

## Version 1.5.0 (2026-06-23)

### 📣 Migration notes

By default, Android telemetry now uses the latest experimental Android semantic conventions. This
renames the current screen attribute from `screen.name` to `app.screen.name` and the crash event
from `device.crash` to `app.crash`. To keep the previous names while migrating, configure
`semanticConventions { useLatestExperimental = false }`.
([#1691](https://github.com/open-telemetry/opentelemetry-android/pull/1691),
[#1819](https://github.com/open-telemetry/opentelemetry-android/pull/1819))

### 🌟 New instrumentation

- Add opt-in thermal status instrumentation that listens for device thermal-status changes
  (API 29+) and emits a `device.thermal_status.change` event per change.
  ([#1801](https://github.com/open-telemetry/opentelemetry-android/pull/1801))
- Add opt-in power save mode instrumentation that listens for device power-save (battery saver)
  mode changes and emits a `device.power_save_mode.change` event per change.
  ([#1811](https://github.com/open-telemetry/opentelemetry-android/pull/1811))

### 📈 Enhancements

- The instrumentation API module is now marked as stable.
  ([#1809](https://github.com/open-telemetry/opentelemetry-android/pull/1809))
- The View click instrumentation now supports long-press, scroll, and fling events.
  ([#1741](https://github.com/open-telemetry/opentelemetry-android/pull/1741),
  [#1780](https://github.com/open-telemetry/opentelemetry-android/pull/1780))
- Agent and core configuration now support disabling each signal API independently, avoiding
  instrumentation overhead for signals that will not be recorded.
  ([#1785](https://github.com/open-telemetry/opentelemetry-android/pull/1785))
- Crash reports now truncate stack traces to 1,000 lines by default.
  ([#1816](https://github.com/open-telemetry/opentelemetry-android/pull/1816))

### 🛠️ Bug fixes

- Network instrumentation now includes carrier information when a SIM is available while the
  device is connected to Wi-Fi.
  ([#1465](https://github.com/open-telemetry/opentelemetry-android/pull/1465))

## Version 1.4.0 (2026-05-19)

### ⚠️⚠️ Breaking changes
 
- Slow rendering instrumentation no longer generates zero-duration spans, only events.
  ([#1729](https://github.com/open-telemetry/opentelemetry-android/pull/1729))
- Remove deprecated sdk ready listeners. Users should use `addOtelReadyListener` instead.
  ([#1731](https://github.com/open-telemetry/opentelemetry-android/pull/1731))
- Disk buffering export scheduling APIs have been reworked for the RUM builder. Use `setExportScheduleEnablement`
  with `ScheduleEnablement` instead of `setExportScheduleHandler`.
  ([#1736](https://github.com/open-telemetry/opentelemetry-android/pull/1736))

### 📈 Enhancements

- The View click instrumentation now supports double-tap events. ([#1681](https://github.com/open-telemetry/opentelemetry-android/pull/1681))
- Agent DSL now supports disabling instrumentations.
  ([#1714](https://github.com/open-telemetry/opentelemetry-android/pull/1714))
- Agent DSL now supports adding session observers.
  ([#1718](https://github.com/open-telemetry/opentelemetry-android/pull/1718))
- HTTP export endpoint configuration now supports `fullUrl` to bypass default signal path
  appending.
  ([#1723](https://github.com/open-telemetry/opentelemetry-android/pull/1723))

## Version 1.3.0 (2026-04-22)

### ⚠️⚠️ Breaking changes

- The minimum supported Android SDK version has been increased from 21 to 23
  ([#1650](https://github.com/open-telemetry/opentelemetry-android/pull/1650))
- The minimum supported Kotlin version has increased from 1.8 to 2.0.
  ([#1489](https://github.com/open-telemetry/opentelemetry-android/pull/1489))

### 🚫 Deprecations

- Deprecate the sdk ready listener in favor of an api listener.
  ([#1597](https://github.com/open-telemetry/opentelemetry-android/pull/1597))

### Migration notes

We continue migrating many components from Java to Kotlin. While we expect to 
remain compatible with Java-based applications, Kotlin support is our 
first priority. See 
[KOTLIN_FIRST.md](https://github.com/open-telemetry/opentelemetry-android/blob/main/docs/KOTLIN_FIRST.md) 
for more information. 

We continue working to stabilize our API surface. In this release, the instrumentation API 
is not yet stable, and has undergone some notable changes that will impact (break) any
custom instrumentation that uses these APIs. This should stabilize in the near future.

### 📈 Enhancements

- Improved generalized flushing behavior of telemetry upon crash.
  ([#1610](https://github.com/open-telemetry/opentelemetry-android/pull/1610))
- Mark the `agent-api`, which contains the `OpenTelemetryRum` interface, as stable.
  ([#1612](https://github.com/open-telemetry/opentelemetry-android/pull/1612))
- Instrumentation API enhancements.
  ([#1645](https://github.com/open-telemetry/opentelemetry-android/pull/1645))
- Mark the `session` module as stable.
  ([#1690](https://github.com/open-telemetry/opentelemetry-android/pull/1690))
- Agent DSL now supports providing global attributes via `globalAttributesSupplier`.
  ([#1593](https://github.com/open-telemetry/opentelemetry-android/pull/1593))
- Agent DSL now supports customizing the exporter SSL context and trust manager.
  ([#1537](https://github.com/open-telemetry/opentelemetry-android/pull/1537))
- Provide guidance for AI-generated PRs and agentic contributions.
  ([#1640](https://github.com/open-telemetry/opentelemetry-android/pull/1640))
- The demo-app now includes an example of OkHttp build-time instrumentation.
  ([#1688](https://github.com/open-telemetry/opentelemetry-android/pull/1688))
- As part of the session API stabilization, several kotlin idiomatic changes were introduced.
  ([#1673](https://github.com/open-telemetry/opentelemetry-android/pull/1673))
- NetworkChange instrumentation now includes an uninstall() implementation.
  ([#1639](https://github.com/open-telemetry/opentelemetry-android/pull/1639))
- OkHttp instrumentation package has been modified.
  ([#1609](https://github.com/open-telemetry/opentelemetry-android/pull/1609))
- It is now possible to provide a client-side TLS certificate and leverage mTLS in exporters.
  ([#1660](https://github.com/open-telemetry/opentelemetry-android/pull/1660))

### 🛠️ Bug fixes

- The `core` module no longer forces `androidx.core` as a transitive dependency.
  ([#1665](https://github.com/open-telemetry/opentelemetry-android/pull/1665))
- The `service` module no longer depends on `androix.navigation`.
  ([#1668](https://github.com/open-telemetry/opentelemetry-android/pull/1668))

### 🧰 Tooling
 
- Release automation regex fix.
  ([#1613](https://github.com/open-telemetry/opentelemetry-android/pull/1613))

## Version 1.2.0 (2026-02-18)

### 📈 Enhancements

- Multiple instrumentation modules have been converted from Java to Kotlin, including ANR, activity,
  fragment, websocket, and network instrumentation.
  ([#1551](https://github.com/open-telemetry/opentelemetry-android/pull/1551),
  [#1552](https://github.com/open-telemetry/opentelemetry-android/pull/1552),
  [#1553](https://github.com/open-telemetry/opentelemetry-android/pull/1553),
  [#1554](https://github.com/open-telemetry/opentelemetry-android/pull/1554),
  [#1557](https://github.com/open-telemetry/opentelemetry-android/pull/1557),
  [#1570](https://github.com/open-telemetry/opentelemetry-android/pull/1570),
  [#1571](https://github.com/open-telemetry/opentelemetry-android/pull/1571),
  [#1572](https://github.com/open-telemetry/opentelemetry-android/pull/1572))
- Added metadata file for integration with the Google Play Console.
  ([#1578](https://github.com/open-telemetry/opentelemetry-android/pull/1578))
- Increase test coverage for sessions.
  ([#1583](https://github.com/open-telemetry/opentelemetry-android/pull/1583))

### 🛠️ Bug fixes

- Fix clock baseline computation to correctly use nanosecond offsets.
  ([#1574](https://github.com/open-telemetry/opentelemetry-android/pull/1574))

### 🧰 Tooling

- Adding support for patch and rc version bump during a release.
  ([#1538](https://github.com/open-telemetry/opentelemetry-android/pull/1538))

## Version 1.1.0 (2026-01-23)

This is a regular monthly release that builds on the following OpenTelemetry dependencies:

* OpenTelemetry java instrumentation [2.24.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.24.0).
* OpenTelemetry java contrib [1.53.0](https://github.com/open-telemetry/opentelemetry-java-contrib/releases/tag/v1.53.0).
* OpenTelemetry java [1.58.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.58.0).

### 📈 Enhancements

- The OpenTelemetry Resource now contains `android.os.api_level`. The value is set 
  to the Android API level used by the application build.
  ([#1455](https://github.com/open-telemetry/opentelemetry-android/pull/1455))
- Add the ability to customize the OpenTelemetry resource via the OpenTelemetryRumInitializer DSL
  ([#1476](https://github.com/open-telemetry/opentelemetry-android/pull/1476))
- The OpenTelemetry Resource now contains the `app.installation.id` attribute. The value
  is set a random UUID which is persisted in SharedPreferences across launches.
  ([#1488](https://github.com/open-telemetry/opentelemetry-android/pull/1488))
- The OpenTelemetryRumInitializer now exposes a means of setting the OpenTelemetry 
  clock. Please note that most users will never need to do this, and an enhanced clock 
  implementation is provided as an internal detail.
  ([#1486](https://github.com/open-telemetry/opentelemetry-android/pull/1486))
- New OpenTelemetry clock implementation that is no longer impacted by deep sleeps.
  This yields more accurate elapsed time semantics for timeouts and background tasks.
  ([#1487](https://github.com/open-telemetry/opentelemetry-android/pull/1487))
- Retry exporting unsuccessfully exported batches
  ([#1493](https://github.com/open-telemetry/opentelemetry-android/pull/1493))

### 🛠️ Bug fixes

- Fix a concurrency issue in the Session Manager
  ([#1419](https://github.com/open-telemetry/opentelemetry-android/pull/1419))
- Add missing default method override in compose click instrumentation.
  ([#1464](https://github.com/open-telemetry/opentelemetry-android/pull/1464))
- Don't obfuscate fragment names
  ([#1490](https://github.com/open-telemetry/opentelemetry-android/pull/1490))

### 🧰 Tooling

- Leverage detekt type resolution for enahanced static analysis.
  ([#1463](https://github.com/open-telemetry/opentelemetry-android/pull/1463))

## Version 1.0.1 (2026-01-07)

* Patch release to drop `-alpha` suffix for the agent module. Sorry for any
  confusion this may have caused.

## Version 1.0.0 (2026-01-07)

⭐ Promote rc.1 to v1.0.0.

This release promotes v1.0.0-rc1 to v1.0.0 without any additional changes.
This release also denotes the first stable version of the OpenTelemetry
Android Agent!

Going forward, we will prevent breaking changes to the agent API until
the next major version. Other modules, including instrumentation, are still
marked as alpha and will each have an individual trajectory toward stability.

Thanks to everyone involved in making this stable release a success!

## Version 1.0.0-rc.1 (2025-11-25)

Good news, everyone! This denotes the first "stable" release candidate (`rc.1`)
of OpenTelemetry Android. In a future release, after we have concluded that
there are no significant issues or changes to the `android-agent` API,
we will drop the `rc` (release candidate) designation and consider the 
`android-agent` a "stable" release.

Take note that even after the `rc` designation is removed, most modules
will still contain an `-alpha` suffix to indicate that they are a future
stability target.

### Migration notes

Please note that, as part of our stabilization effort, we have introduced
a few breaking changes in this release. The `OpenTelemetryRumInitializer` API, 
which we expect most users to be leveraging, should _not_ have breaking 
changes in this release (with one exception noted below).

Users who may have been utilizing the `OpenTelemetryRumBuilder` class directly
through a transitive dependency from the `android-agent` module, without declaring
a direct dependency on the `core` module, will have compilation errors.
These errors can be resolved by declaring a direct gradle dependency on the
`core` module.

By default, the agent now enables gzip compression for exported data.
Most users should benefit from this, but if gzip is not desired it may 
be disabled by setting `compression = Compression.NONE` in the `httpExport`
block of the agent configuration. 

### ⚠️⚠️ Breaking changes

- The OpenTelemetryRumBuilder is now a Kotlin class.
  ([#1372](https://github.com/open-telemetry/opentelemetry-android/pull/1372))
- Gzip compression is now enabled by default for exporters.
  ([#1360](https://github.com/open-telemetry/opentelemetry-android/pull/1360))
- Drop `RUM_SDK_VERSION` in favour of `TELEMETRY_SDK_VERSION`
  ([#1365](https://github.com/open-telemetry/opentelemetry-android/pull/1365))
- Move OpenTelemetryRum to a new API module.
  ([#1387](https://github.com/open-telemetry/opentelemetry-android/pull/1387))

### 🌟 New instrumentation

- New instrumentation that reports screen orientation changes.
  ([#1333](https://github.com/open-telemetry/opentelemetry-android/pull/1333))

### 📈 Enhancements

- Activity and Fragment instrumentation may now be uninstalled.
  ([#1369](https://github.com/open-telemetry/opentelemetry-android/pull/1369))

### 🛠️ Bug fixes

- Add compat fix for obtaining the thread id on versions >= `BAKLAVA` (36).
  ([#1346](https://github.com/open-telemetry/opentelemetry-android/pull/1346))
- Rename event name `event.app.widget.click` to [`app.widget.click`](https://opentelemetry.io/docs/specs/semconv/app/app-events/#event-appwidgetclick)
  ([#1391](https://github.com/open-telemetry/opentelemetry-android/pull/1391))
- Add `openTelemetry` getter to `OpenTelemetryRum` to fix breaking API change
  ([#1373](https://github.com/open-telemetry/opentelemetry-android/pull/1373))
- Fix metrics aggregation temporality when using disk buffering.
  ([#1405](https://github.com/open-telemetry/opentelemetry-android/pull/1405))
- Fix instrumentation ordering problem, which could prevent `session.start` event from firing in some cases.
  ([#1413](https://github.com/open-telemetry/opentelemetry-android/pull/1413))
- Enable disk buffering by default.
  ([#1416](https://github.com/open-telemetry/opentelemetry-android/pull/1416))

### 🧰 Tooling

- Remove final remaining usages of mockito in favor of mockk.
  ([#1362](https://github.com/open-telemetry/opentelemetry-android/pull/1362))

## Version 0.16.0 (2025-10-24)

__Note: This version is not the first release candidate. We had previously announced that
the October 2025 release would be our first release candidate, but this effort is temporarily
paused.__

We are still soliciting feedback from users as we approach a 1.0.0 milestone and
mark the `android-agent` and `OpenTelemetryRumInitializer` api stable. Please see
[#1257](https://github.com/open-telemetry/opentelemetry-android/issues/1257)
to join the discussion.

The full list of commits included in this release
[may be viewed here](https://github.com/open-telemetry/opentelemetry-android/compare/release/v0.15.x...release/v0.16.x).

### ⚠️⚠️ Breaking changes
- Removing OTelRumConfig from initializer
  ([#1272](https://github.com/open-telemetry/opentelemetry-android/pull/1272))
- `SessionStorage` and `SessionIdGenerator` are now internal interfaces.
  ([#1278](https://github.com/open-telemetry/opentelemetry-android/pull/1278))

### 📣 Migration notes
- The agent initializer now uses a typesafe DSL for configuration parameters.
  Existing users of the initialization API may need to made some modifications,
  but we think this is a nice extensible pattern for the initializer. 
- Unstable APIs now leverage a new `@Incubating` annotation, which leverages the 
  kotlin compiler to emit warnings about use of unstable APIs
  ([#1238](https://github.com/open-telemetry/opentelemetry-android/pull/1238))

### 📈 Enhancements
- Add functional interfaces to support config DSL via agent initializer.
  ([#1275](https://github.com/open-telemetry/opentelemetry-android/pull/1275))
- Config for disabling default instrumentations via agent initializer.
  ([#1273](https://github.com/open-telemetry/opentelemetry-android/pull/1273))
- Enhanced detection of `service.name` when the application label is populated with build
  placeholders.
  ([#1302](https://github.com/open-telemetry/opentelemetry-android/pull/1302))

### 🧰 Tooling
- Testing now uses Marshmallow as a lower bound.
  ([#1230](https://github.com/open-telemetry/opentelemetry-android/pull/1230))
- Improve PR code coverage reporting by running codecov on main branch
  ([#1236](https://github.com/open-telemetry/opentelemetry-android/pull/1236))
- Update main CI build from Java 17 to Java 21.
  ([#1317](https://github.com/open-telemetry/opentelemetry-android/pull/1317))

## Version 0.15.0 (2025-09-18)

### ⚠️⚠️ Breaking changes

- Drop volley instrumentation.
  ([#1228](https://github.com/open-telemetry/opentelemetry-android/pull/1228))

### 📈 Enhancements

- Introduce configuration DSL for `OpenTelemetryRumInitializer`
  ([#1198](https://github.com/open-telemetry/opentelemetry-android/pull/1198))
- Refactor jank to use events instead of zero-duration spans  
  ([#1175](https://github.com/open-telemetry/opentelemetry-android/pull/1175))
- Add experimental ability to close Services
  ([#1196](https://github.com/open-telemetry/opentelemetry-android/pull/1196))
- Add more warning logs in Network detection  
  ([#1205](https://github.com/open-telemetry/opentelemetry-android/pull/1205))

### 🧰 Tooling

- Drop API 21 (Lollipop) test automation with Robolectric.
  ([#1189](https://github.com/open-telemetry/opentelemetry-android/pull/1189))

## Version 0.14.0 (2025-08-21)

### 📣 Migration notes

- Volley HTTP instrumentation is now marked as deprecated and will be removed in 0.20.0.
  Volley has [not seen a release in about 4 years](https://github.com/google/volley/releases)
  and it is unlikely that it has much adoption. As a result, we have chosen to halt development
  of the instrumentation in `opentelemetry-android`.
  [#1145](https://github.com/open-telemetry/opentelemetry-android/pull/1145)

### 🛠️ Bug fixes
- Allow empty global attributes from empty Supplier at startup
  ([#1102](https://github.com/open-telemetry/opentelemetry-android/pull/1102))
- Fix build warning for duplicate module namespace in manifest
  ([#1136](https://github.com/open-telemetry/opentelemetry-android/pull/1136))

### 📈 Enhancements
- Updated ANR data model from span to log event
  ([#1101](https://github.com/open-telemetry/opentelemetry-android/pull/1101))
- Experimental OpenTelemetryRum.shutdown() and instrumentation uninstall
  ([#1109](https://github.com/open-telemetry/opentelemetry-android/pull/1109))
- build: bump compileSdkVersion to 36
  ([#1122](https://github.com/open-telemetry/opentelemetry-android/pull/1122))
- Remove READ_PHONE_STATE permission and update docs
  ([#1129](https://github.com/open-telemetry/opentelemetry-android/pull/1129))
- Okhttp jvm android resolution
  ([#1155](https://github.com/open-telemetry/opentelemetry-android/pull/1155))
- Update network fetch - Use relevant APIs and permissions across different API Levels
  ([#1147](https://github.com/open-telemetry/opentelemetry-android/pull/1147))

## Version 0.13.0 (2025-07-24)

- Alter FilteringSpanExporter to leverage common code from contrib
  ([#1043](https://github.com/open-telemetry/opentelemetry-android/pull/1043))
- Instrumentation docs now include installation instructions
  ([#1068](https://github.com/open-telemetry/opentelemetry-android/pull/1068))
- OpenTelemetry Android BOM now includes upstream components (instrumentation, sdk, api)
  ([#1075](https://github.com/open-telemetry/opentelemetry-android/pull/1075))
- Update docs to reflect that desugaring is required for minSdk < 26
  ([#1085](https://github.com/open-telemetry/opentelemetry-android/pull/1085))
- Include service.version in the default AndroidResource
  ([#1087](https://github.com/open-telemetry/opentelemetry-android/pull/1087))

## Version 0.12.0 (2025-07-08)

### 🌟 New instrumentation

- Capture click events for compose
  ([#1002](https://github.com/open-telemetry/opentelemetry-android/pull/1002))
- Capture click events for non-compose views
  ([#953](https://github.com/open-telemetry/opentelemetry-android/pull/953))

### 📈 Enhancements

- Agent initialization api
  ([#945](https://github.com/open-telemetry/opentelemetry-android/pull/945))
- Enable disk buffering by default in the demo app
  ([#988](https://github.com/open-telemetry/opentelemetry-android/pull/988))
- Exposing SessionProvider setter
  ([#979](https://github.com/open-telemetry/opentelemetry-android/pull/979))
- Exposing instrumentation api as agent api
  ([#1007](https://github.com/open-telemetry/opentelemetry-android/pull/1007))
- Use semantic conventions in click instrumentation
  ([#1008](https://github.com/open-telemetry/opentelemetry-android/pull/1008))
- add convenience event emitting api to OpenTelemetryRum
  ([#892](https://github.com/open-telemetry/opentelemetry-android/pull/892))

### 🧰 Tooling

- Move SessionConfig up
  ([#959](https://github.com/open-telemetry/opentelemetry-android/pull/959))
- Remove runtime dep on androidx fragment navigiation from modules that don't strictly need it
  ([#961](https://github.com/open-telemetry/opentelemetry-android/pull/961))
- Agent default instrumentation config
  ([#976](https://github.com/open-telemetry/opentelemetry-android/pull/976))
- update sonatype urls
  ([#999](https://github.com/open-telemetry/opentelemetry-android/pull/999))

## Version 0.11.0 (2025-04-15)

### 📣 Migration notes

Please be aware that the maven coordinates for many instrumentation modules
have changed. Details can be found [here](https://github.com/open-telemetry/opentelemetry-android/pull/926).

### ⚠️⚠️ Breaking changes

- Remove `setSessionTimeout()` on `OtelRumConfig` in favor of new `setSessionConfig()`.([#887](https://github.com/open-telemetry/opentelemetry-android/pull/887))
- Update Fragment and Activity attribute names. ([#920](https://github.com/open-telemetry/opentelemetry-android/pull/920))

### 🌟 New instrumentation

- Generate events for OkHttp Websocket events
  ([#863](https://github.com/open-telemetry/opentelemetry-android/pull/863))**
- Add build-time `android.util.Log` call-site substitutions
  ([#911](https://github.com/open-telemetry/opentelemetry-android/pull/911))

### 📈 Enhancements

- Support custom attribute extractors to auto-http instrumentations
  ([#867](https://github.com/open-telemetry/opentelemetry-android/pull/867))
- Allow users to configure suppression of some instrumentations.
  ([#883](https://github.com/open-telemetry/opentelemetry-android/pull/883))
- Use event name for crash event (instead of attr)
  ([#894](https://github.com/open-telemetry/opentelemetry-android/pull/894))
- Migrate network change event from zero-duration span to (log-based) event.
  ([#895](https://github.com/open-telemetry/opentelemetry-android/pull/895))

### 🛠️ Bug fixes

- Fix instrumentation publication collisions
  ([#926](https://github.com/open-telemetry/opentelemetry-android/pull/926))

## Version 0.10.0 (2025-03-06)

- This version builds on opentelemetry-java-instrumentation
  [v2.13.3](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.13.3).

### ⚠️⚠️ Breaking changes

- New maven coordinates for http client instrumentations ([#791](https://github.com/open-telemetry/opentelemetry-android/pull/791))
  - `okhttp-3.0-library` -> `instrumentation-okhttp-3.0-library`
  - `okhttp-3.0-agent` -> `instrumentation-okhttp-3.0-agent`
  - `httpurlconnection-library` -> `instrumentation-httpurlconnection-library`
  - `httpurlconnection-agent` -> `instrumentation-httpurlconnection-agent`
- Remove deprecated `exception.escaped` attribute from crash events ([#796](https://github.com/open-telemetry/opentelemetry-android/pull/796))
- `DiskBufferingConfiguration` renamed to `DiskBufferingConfig` ([#753](https://github.com/open-telemetry/opentelemetry-android/pull/753))
- Remove `ServiceManager` instance from `InstallationContext` ([#763](https://github.com/open-telemetry/opentelemetry-android/pull/763))
- Remove hard-coded `exception.escaped` attribute from crashes ([#796](https://github.com/open-telemetry/opentelemetry-android/pull/796))
- Drop support for Kotlin 1.7 ([#869](https://github.com/open-telemetry/opentelemetry-android/pull/869))

### 📈 Enhancements

- The android-agent module now publishes a Bill of Materials (BOM).
  This BOM can be used to coordinate platform dependency versions across the various
  modules contained in opentelemetry-android ([#809](https://github.com/open-telemetry/opentelemetry-android/pull/809))
- Add ability to enable verbose debug for disk buffering config ([#753](https://github.com/open-telemetry/opentelemetry-android/pull/753))
- Ensure current screen attribute is included in logs, when configured ([#785](https://github.com/open-telemetry/opentelemetry-android/pull/785))
- Default max cache size for disk buffering reduced from 60MB to 10MB ([#822](https://github.com/open-telemetry/opentelemetry-android/pull/822))
- Improve concurrency/threading for initialization events ([#836](https://github.com/open-telemetry/opentelemetry-android/pull/836))
- Remove minimum disk buffering cache size requirement and pre-allocation ([#828](https://github.com/open-telemetry/opentelemetry-android/pull/828))
- Add ability to customize the directory used for disk buffering ([#871](https://github.com/open-telemetry/opentelemetry-android/pull/871))

## Version 0.9.0 (2025-01-15)

- This version builds on opentelemetry-java-instrumentation
  [v2.11.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.11.0).

### ⚠️⚠️Breaking changes

A reminder that this project is still alpha and may contain breaking changes
from release-to-release prior to v1.0.0.

- The `AndroidInstrumentation.install()` method signature has changed. Any 3rd-party
  instrumentation written to this interface will need to be updated.
  ([#671](https://github.com/open-telemetry/opentelemetry-android/pull/671))

### 📈 Enhancements

- Add the current screen name to crash events.
  ([#704](https://github.com/open-telemetry/opentelemetry-android/pull/704))
- Add R8 consumer rules.
  ([#685](https://github.com/open-telemetry/opentelemetry-android/pull/685))
- Append the session id attribute to all LogRecords.
  ([#697](https://github.com/open-telemetry/opentelemetry-android/pull/697))
- Add support for wired network types in the network detector.
  ([#673](https://github.com/open-telemetry/opentelemetry-android/pull/673))
- Add ability to generate session start/end events. This feature is currently opt-in.
  ([#717](https://github.com/open-telemetry/opentelemetry-android/pull/717),
   [#719](https://github.com/open-telemetry/opentelemetry-android/pull/719))
- Support newer Android network APIs for API >=29.
  ([#736](https://github.com/open-telemetry/opentelemetry-android/pull/736))

## Version 0.8.0 (2024-10-18)

### 📈 Enhancements

- HttpURLConnection instrumentation migration to AutoService API
  ([#592](https://github.com/open-telemetry/opentelemetry-android/pull/592))
- Make HttpURLConnection connection inactivity timeout configurable and add test for harvester code
  ([#569](https://github.com/open-telemetry/opentelemetry-android/pull/569))
- Expose additional disk buffering configuration
  ([#596](https://github.com/open-telemetry/opentelemetry-android/pull/596))
- Many enhancements to the Android
  [demo-app](https://github.com/open-telemetry/opentelemetry-android/tree/main/demo-app).
  [#545](https://github.com/open-telemetry/opentelemetry-android/pull/545),
  [#554](https://github.com/open-telemetry/opentelemetry-android/pull/554),
  [#568](https://github.com/open-telemetry/opentelemetry-android/pull/568),
  [#570](https://github.com/open-telemetry/opentelemetry-android/pull/570),
  [#577](https://github.com/open-telemetry/opentelemetry-android/pull/577),
  [#584](https://github.com/open-telemetry/opentelemetry-android/pull/584),
  [#598](https://github.com/open-telemetry/opentelemetry-android/pull/598),
  [#604](https://github.com/open-telemetry/opentelemetry-android/pull/604),
  [#605](https://github.com/open-telemetry/opentelemetry-android/pull/605),
  [#627](https://github.com/open-telemetry/opentelemetry-android/pull/627),
  [#634](https://github.com/open-telemetry/opentelemetry-android/pull/634)

### 🛠️ Bug fixes
- Ending "Paused" span for a fragment.
  ([#591](https://github.com/open-telemetry/opentelemetry-android/pull/591))
- start AppStart span when installing activity instrumentation
  ([#578](https://github.com/open-telemetry/opentelemetry-android/pull/578))


## Version 0.7.0 (2024-08-14)

### 🚧 Refactorings

- Implementing an instrumentation API to handle auto instrumentations.
  ([#396](https://github.com/open-telemetry/opentelemetry-android/pull/396)) This change included:
    - The old module `android-agent` was renamed to `core` and a new `android-agent` module was
      created to bring together the core functionalities plus the default instrumentations.
    - The following modules were refactored to implement the new `AndroidInstrumentation` api and to
      invert their dependency with the `core` module so that the `core` isn't aware of
      them: `activity`, `anr`, `crash`, `fragment`, `network`, `slowrendering`, `startup`.
    - (Breaking) The config options related to auto instrumentations that used to live
      in `OtelRumConfig` were move to each instrumentation's `AndroidInstrumentation`
      implementation. This means that the way to configure auto instrumentations now must be done
      via
      the `AndroidInstrumentationLoader.getInstrumentation(AndroidInstrumentationImpl::class.java)`
      method where `AndroidInstrumentationImpl` must be replaced by the implementation type that
      will be configured. Each implementation should contain helper functions (setters, adders, etc)
      to allow configuring itself whenever needed.

### 🌟 New instrumentation

- Http/sURLConnection auto instrumentation.
  ([#133](https://github.com/open-telemetry/opentelemetry-android/pull/133))

### 📈 Enhancements

- Logs are now exported to stdout by
  default. ([#424](https://github.com/open-telemetry/opentelemetry-android/pull/424))
- New method to customize log exporter:
  addLogRecordExporterCustomizer() ([#424](https://github.com/open-telemetry/opentelemetry-android/pull/424))
- Adding RUM initialization
  events. ([#397](https://github.com/open-telemetry/opentelemetry-android/pull/397))
- Upgrading Kotlin to 2.0.0
  ([#388](https://github.com/open-telemetry/opentelemetry-android/pull/388))
- Adding Hanson and Manoel as approvers.
  ([#413](https://github.com/open-telemetry/opentelemetry-android/pull/413))

### 🧰 Tooling

- Not adding artifacts to the GH release page.
  ([#385](https://github.com/open-telemetry/opentelemetry-android/pull/385))
- Populating the session id on screen for the demo app.
  ([#402](https://github.com/open-telemetry/opentelemetry-android/pull/402))
- Setting up docker compose files for the demo app.
  ([#426](https://github.com/open-telemetry/opentelemetry-android/pull/426))
- Running android tests as part of daily checks.
  ([#509](https://github.com/open-telemetry/opentelemetry-android/pull/509))
- Adding a cart to the demo app.
  ([#518](https://github.com/open-telemetry/opentelemetry-android/pull/518))
- Demo app improvements.
  ([#497](https://github.com/open-telemetry/opentelemetry-android/pull/497),
  [#507](https://github.com/open-telemetry/opentelemetry-android/pull/507),
  [#414](https://github.com/open-telemetry/opentelemetry-android/pull/414))

## Version 0.6.0 (2024-05-22)

This version of OpenTelemetry Android is built on:

* OpenTelemetry Java
  Instrumentation [2.4.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.4.0)
* OpenTelemetry Java
  Contrib [1.34.0-alpha](https://github.com/open-telemetry/opentelemetry-java-contrib/releases/tag/v1.35.0)
* OpenTelemetry
  SDK [1.38.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.38.0)

### 🌟 New instrumentation

- Experimental Volley http client
  instrumentation [#291](https://github.com/open-telemetry/opentelemetry-android/pull/291).

### 📈 Enhancements

- There is now an initial version of an OpenTelemetry Android demo
  app. [#338](https://github.com/open-telemetry/opentelemetry-android/pull/338)
- Session timeout duration is now configurable beyond the 15 minute
  default [#330](https://github.com/open-telemetry/opentelemetry-android/pull/330)

### 🛠️ Bug fixes

- Scheduled components now use fixed delay instead of fixed
  rate [#332](https://github.com/open-telemetry/opentelemetry-android/pull/332).

### 🧰 Tooling

- A variety of small tweaks to the build process to make it smoother and more consistent with other
  OpenTelemetry Java repos.

## Version 0.5.0 (2024-04-23)

⚠️⚠️⚠️ There are considerable breaking changes in this release.

Breaking changes include considerable restructuring of the overall project layout. This provides a
much more modularized project that publishes more granular instrumentation modules. Note that as a
result of this, the topmost dependency is changing its name
to `io.opentelemetry.android:android-agent`.

### 📈 Enhancements

- Append global attributes to logs signal.
  ([#266](https://github.com/open-telemetry/opentelemetry-android/pull/266))
- Change crash reporting to send a LogRecord instead of Span.
  ([#237](https://github.com/open-telemetry/opentelemetry-android/pull/237))
- Restructure
  modules ([#267](https://github.com/open-telemetry/opentelemetry-android/pull/267), [#269](https://github.com/open-telemetry/opentelemetry-android/pull/269),
  and [#276](https://github.com/open-telemetry/opentelemetry-android/pull/276))
- Update upstream deps
  ([#301](https://github.com/open-telemetry/opentelemetry-android/pull/301)
  and [#304](https://github.com/open-telemetry/opentelemetry-android/pull/304))
- Update README re: desugaring
  ([#309](https://github.com/open-telemetry/opentelemetry-android/pull/309))

### 🛠️ Bug fixes

- Ensure that services are initialized via ServiceManager when `OpenTelemetryRum` is built.
  ([#272](https://github.com/open-telemetry/opentelemetry-android/pull/272))
- Start the `ServiceManager` itself when `OpenTelemetryRum` is built.
  ([#278](https://github.com/open-telemetry/opentelemetry-android/pull/278))

### 🧰 Tooling

- Update Release process
  ([#300](https://github.com/open-telemetry/opentelemetry-android/pull/300))
- Adding '-alpha' to all modules' versions
  ([#297](https://github.com/open-telemetry/opentelemetry-android/pull/297))

## Version 0.4.0 (2024-03-04)

- Update
  to [opentelemetry-java-instrumentation 1.32.1](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v1.32.1)
- Update
  to [opentelemetry-java sdk 1.35.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.35.0)
- Wire up support for ANRs, crash reporting, and slow rendering detection, with configurability
  support (#192)
- Fix okhttp instrumentation to include known http methods (#215)
- Finish adding initial implementation of through-disk buffering support (#194, #221)

## Version 0.3.0 (2023-12-13)

- Update
  to [opentelemetry-java-instrumentation 1.32.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v1.32.0)
- Update
  to [opentelemetry-java sdk 1.33.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.33.0)
- Stabilizing support for okhttp automatic build-time instrumentation (#159)

## Version 0.2.0 (2023-10-20)

This is a regular monthly cadence release, which follows the releases of
opentelemetry-java-instrumentation and opentelemetry-java (core/sdk).

- Update
  to [opentelemetry-java-instrumentation 1.31.0](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v1.31.0)
- Update
  to [opentelemetry-java sdk 1.31.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.31.0)
- BREAKING - Update to latest java semantic conventions (#114)
    - `net.host.connection.type` -> `network.connection.type`
    - `net.host.carrier.icc` -> `network.carrier.icc`
    - `net.host.carrier.mcc` -> `network.carrier.mcc`
    - `net.host.carrier.mnc` -> `network.carrier.mnc`
    - `net.host.carrier.name` -> `network.carrier.name`
    - `net.host.connection.type` -> `network.connection.type`
    - `net.host.connection.subtype` -> `network.connection.subtype`
- Add experimental support for okhttp automatic build-time instrumentation (#64, #110)

## Version 0.1.0 (2023-09-13)

This version marks the first baseline release of `opentelemetry-android` instrumentation.
This project is classified as experimental.

## 📈 Enhancements

* Update to upstream otel sdk 1.29.0 (#75)
* Add `OpenTelemetryRumBuilder.addPropagatorCustomizer()` to allow user to customize trace
  propagation (#71)
