# ADR-0015: Periodic background sync in the trial; push nudges later

**Status:** Accepted (by the owner on 2026-12-23)\
**Date:** 2026-12-22

## Context

Reminders are local notifications built from the phone's copy of the plan
(ADR-0008). If the plan changes somewhere other than this phone (another
phone, the server's scheduled re-planning, a helper in phase 6), the
reminders only follow once the phone syncs (slice 004 AC-21). ADR-0008
chose content-free push nudges through APNs (Pushy) and FCM for that. FCM on
Android needs Google's Firebase SDK and a `google-services.json`, which the
slice 003 AC-45 scan forbids, and APNs needs the Apple Developer account
(design §11). On 2026-12-22 the owner chose background sync for the trial
and push after it (slice 004 OQ-1 #132, option (c)).

## Decision

- In the trial the phone syncs when the app opens, when it comes to the
  foreground, when the network returns, and on a periodic background sync.
- Android: `androidx.work:work-runtime` (WorkManager, Apache-2.0) runs a
  periodic sync with a network constraint, about every 15 to 30 minutes
  (15 minutes is WorkManager's minimum), then reschedules reminders.
- iOS: the `BackgroundTasks` framework (`BGAppRefreshTask`); iOS decides
  when it runs.
- The push-nudge part of ADR-0008 is postponed until after the trial. No
  push library, Firebase SDK, device-token table or Apple key is added now.

## Alternatives considered

- **Push nudges now (ADR-0008 as written):** adds Google's Firebase SDK to
  the Android app (a new third-party SDK and a scan exception) and needs the
  Apple key before the trial; most trial changes happen on the same phone.
- **A self-made AlarmManager loop on Android:** re-implements what
  WorkManager does (constraints, Doze, reboot) with more risk.
- **No background sync:** reminders could stay stale until the app is
  opened.

## Consequences

- A change made elsewhere reaches reminders within about 15–30 minutes on
  Android, and at times iOS picks on iPhone.
- WorkManager is added to the library table (Android only).
- After the trial, push nudges can be added as ADR-0008 describes, with a
  new ADR for the Firebase SDK if it is still needed.
