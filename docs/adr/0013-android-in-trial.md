# ADR-0013: Android app in the first trial

**Status:** Accepted (by the owner on 2026-12-11)\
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
  *Note 2026-12-12: with AGP 9 the shared modules use the KMP Android library plugin (`com.android.kotlin.multiplatform.library`) instead of `androidTarget`; Compose Multiplatform 1.13 requires AGP 9.1+, Gradle 9.6, compileSdk 37.1.*
- Reminders use NotificationManager and AlarmManager (ADR-0008). On Android 14
  and later the app asks for the exact-alarm permission, and it asks for the
  notification permission on Android 13 and later.
- The content-free sync nudge on Android uses FCM HTTP v1 (already in the
  library table). No task text in the payload (design §8).
- **Distribution (owner's choice, 2026-12-11):** a signed release APK, built in
  CI and downloaded from the owner's server on the NAS (behind the same
  Caddy/TLS as the Stow server, on a link given only to testers). The signing
  key lives in CI secrets, never in the repository. Fixes during the trial
  ship as a new APK that the tester installs by hand; the owner tells testers
  when one is out. An in-app "new version available" notice is not part of
  this ADR. If the owner wants it, it is added as a phase 7 (trial polish)
  item, and the check may only call the owner's server (design §8).

## Alternatives considered

- **Google Play internal testing:** Play Store installs and automatic
  updates, but needs a Google Play developer account.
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
- No Google Play account is needed. Testers must allow installs from unknown
  sources once, and install each fix by hand, so fixes during the trial week
  should be batched.
- The APK download link is part of the trial gate: it is not shared before the
  owner has dogfooded.
