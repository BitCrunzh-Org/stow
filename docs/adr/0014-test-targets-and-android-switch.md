# ADR-0014: Test-only JVM targets and an Android build switch

**Status:** Accepted (owner, 2026-12-12)\
**Date:** 2026-12-12

## Context

Slice 003 (`specs/003-user-app/`) builds the phone app. Most of its risk is
in `shared/client` (sync engine, queue, store, view logic) and in the
screens in `shared/ui`.

- The architecture lists the targets of `shared/client` and `shared/ui` as
  Android, iOS and Wasm ("Repository layout"). None of those runs tests
  quickly on a Linux machine without an emulator or a Mac.
- The library table allows "Compose UI tests". Compose Multiplatform can run
  them headless on the JVM (`runComposeUiTest` on the desktop target), in
  the normal `./gradlew check`.
- The agent sandbox cannot download from Google's Maven repository
  (`dl.google.com`, ADR-0013 "Consequences"), where the Android Gradle
  Plugin and the AndroidX libraries live. If a module applies the Android
  Gradle Plugin, the whole Gradle build fails to configure there, so agents
  could not run any check, not even the planner's.
- iOS builds need macOS (ADR-0002).

## Decision

1. `shared/client` and `shared/ui` get a **JVM target used only for tests**,
   as `shared/domain`, `shared/planner` and `shared/api` already have through
   the `stow.kotlin-multiplatform` convention plugin. Nothing ships on the
   JVM. Sync, store and view-logic tests run on the JVM with Ktor's
   `MockEngine` and SQLDelight's JVM SQLite driver (in memory). Screen tests
   run with Compose UI tests on the JVM.
2. **Android is switched on where an Android SDK is present:** the
   convention plugins add the `androidTarget` (and Android library set-up)
   and include `apps/android` only when `ANDROID_HOME`/`ANDROID_SDK_ROOT` or
   `sdk.dir` in `local.properties` is set, or `-Pstow.android=true` is
   given; `-Pstow.android=false` turns it off. GitHub's Linux runners have
   the SDK, so CI always builds and tests Android in the `build` job. The
   sandbox leaves Android out and still runs every other check.
   *Note 2026-12-12: with AGP 9 the shared modules use the KMP Android library plugin (`com.android.kotlin.multiplatform.library`) instead of `androidTarget`; Compose Multiplatform 1.13 requires AGP 9.1+, Gradle 9.6, compileSdk 37.1.*
3. iOS stays as it is: compiled and tested on macOS only (a macOS CI job
   added by the owner).

## Alternatives considered

- **Android always on, no JVM target in `shared/ui`:** screen tests only as
  Android instrumented tests on an emulator in CI (slow, flaky), and agents
  cannot build anything in the sandbox.
- **JVM target, but screen tests only on Android in CI:** keeps the
  architecture's target list exact, but loses fast screen tests.
- **A separate `shared/presentation` module for view logic:** more modules
  for little gain; the pure view logic goes in `shared/client` instead.

## Consequences

- `docs/architecture.md` "Repository layout" says, when this is accepted:
  `shared/client` and `shared/ui` (android, ios, wasmJs; jvm for tests).
- A check that passes in the sandbox can still fail in CI on the Android
  parts; screen tasks are only done when CI is green.
- Compose and AndroidX libraries also come from Google's Maven repository,
  so `shared/ui` cannot be built in the sandbox either, unless the owner
  allows that host in the agent environment (slice 003 OQ-13).
- The JVM target of `shared/ui` must never be shipped as a desktop app
  without a new ADR.
