# Upgrading to OpenTelemetry Android 2.0

> [!NOTE]
> OpenTelemetry Android 2.0 is currently unreleased.

This document describes the changes between OpenTelemetry Android 1.0 and 2.0 that may affect existing integrations, along with instructions on how to migrate your code and configuration.

## Minimum supported versions

### Android API 24

The minimum supported Android API level is now 24 (Android 7.0), up from 23. Apps with a lower
`minSdk` must raise it to 24 to depend on 2.0:

```kotlin
android {
    defaultConfig {
        minSdk = 24
    }
}
```

### Kotlin 2.2

The minimum supported Kotlin version is now 2.2, up from 2.1. Published modules are compiled with
Kotlin API and language version 2.2 and depend on `kotlin-stdlib` 2.2.0, so apps must build with
the Kotlin Gradle plugin 2.2.0 or newer. `coroutines-library` still requires Kotlin 2.3.
