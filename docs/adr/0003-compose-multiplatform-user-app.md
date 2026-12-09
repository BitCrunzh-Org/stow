# ADR-0003: Compose Multiplatform for the user app on iPhone and Android

**Status:** Proposed\
**Date:** 2026-12-09

## Context

The user app starts on iPhone, must follow on Android, and the views spec lists
"the user app on web" for later. It needs local notifications with Done and
Postpone buttons, offline storage, drag and drop in the week view, Danish text,
and a calm, simple look.

## Decision

- One Compose Multiplatform UI in `shared/ui` for Android and iOS (stable on
  both), with thin app shells in `apps/android` and `apps/ios`.
- Navigation and view models: JetBrains Navigation Compose and Lifecycle
  ViewModel for Multiplatform. Dependency injection: Koin.
- Platform features (notifications, time-sensitive notifications, Focus modes)
  go behind small `expect`/`actual` interfaces with native code per platform.
- Strings in Compose Multiplatform resources, Danish first.

## Alternatives considered

- **Shared logic with native UIs (SwiftUI on iPhone, Jetpack Compose on
  Android):** best platform feel, but two UIs to build for a one-week trial.
- **Expo/React Native:** see ADR-0002.

## Consequences

- The same screens can run on web (ADR-0004), which gives the helper's
  "User's view" and a future user web app.
- iOS look and feel comes from our own theme, not from UIKit controls; the
  design must be checked on a real iPhone.
