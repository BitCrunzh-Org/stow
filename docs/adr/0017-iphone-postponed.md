# ADR-0017: iPhone app postponed from the first trial

**Status:** Proposed\
**Date:** 2026-12-23

## Context

ADR-0013 put both iPhone and Android in the first trial. Building, testing
and signing the iPhone app needs a Mac (Xcode, the iOS simulator, TestFlight).
The owner has no Mac (owner, 2026-12-23: "Udsæt iphone support, jeg har ikke
nogen Mac").

## Decision

- The first trial ships the **Android app and the helper web app only**.
- The iOS targets stay in the shared modules (`ios*` in Kotlin Multiplatform,
  ADR-0003), so the shared code keeps compiling for iOS where CI can, but no
  iPhone-only work is done until a Mac is available:
  - slice 003: T-5 iOS half (Keychain), T-18 iOS shell;
  - slice 004: T-15 iOS scheduler, the iPhone parts of AC-11 and AC-14 … AC-15,
    and the iPhone column of the walk-through;
  - TestFlight distribution (ADR-0010).
- The trial gate (`specs/trial-readiness.md`) applies to the Android APK and
  the helper web app only.
- Android-only work that was grouped with iPhone work (slice 003 T-5 Android
  Keystore token store) goes ahead now.

## Consequences

- Testers need an Android phone.
- iPhone work resumes when the owner has a Mac (own or a hosted macOS CI
  runner); this ADR is then superseded.
