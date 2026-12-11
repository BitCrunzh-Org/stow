# ADR-0013: Android app in the first trial

**Status:** Proposed\
**Date:** 2026-12-11

## Context

The owner needs the user app on Android for the first trial (2026-12-11), not
later. ADR-0003 already chose one Compose Multiplatform UI for Android and iOS
with an `apps/android` shell, but the trial scope, build tooling and
distribution only covered the iPhone.

## Decision

- The trial build of the user app runs on **iPhone and Android** from the same
  `shared/ui` screens. Both ship in the first trial.
- Android is built with the **Android Gradle Plugin** and the Android SDK
  (`androidTarget` in the shared modules, `apps/android` shell). Minimum SDK
  26 (Android 8.0); target the newest stable SDK.
- Reminders use NotificationManager and AlarmManager (ADR-0008). On Android 14
  and later the app asks for the exact-alarm permission, and it asks for the
  notification permission on Android 13 and later.
- The content-free sync nudge on Android uses FCM HTTP v1 (already in the
  library table). No task text in the payload (design §8).
- **Distribution:** Google Play internal testing, built in CI and uploaded with
  fastlane `supply`. Fixes during the trial ship as new internal-testing
  builds. (Pending the owner's choice; alternatives below.)

## Alternatives considered

- **APK from the owner's server:** no Google account, but testers must allow
  unknown sources and install every fix by hand.
- **Firebase App Distribution:** free and invite by email, but testers need an
  extra tester app and it adds another Google service.
- **Android later (the old scope):** not possible, the owner's first trial
  needs it.

## Consequences

- CI builds and tests Android on a Linux runner. The cloud agent sandbox
  cannot download the Android SDK or AGP (dl.google.com is blocked), so
  Android builds are checked in CI only.
- The trial gate covers Android too: no build reaches testers until the owner
  has dogfooded and filled in `specs/trial-readiness.md`.
- Every screen and reminder must be checked on a real Android phone as well as
  a real iPhone. Platform features differ: iPhone Focus modes and
  time-sensitive notifications, Android Do Not Disturb and exact alarms.
- A Google Play developer account (one-time fee) is needed before the trial.
