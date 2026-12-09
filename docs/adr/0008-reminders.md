# ADR-0008: Local reminders; push only as content-free nudges

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Reminders must arrive offline (views spec). Task text must not leave the EU
host except to the user's own devices (technical design §8).

## Decision

- The phone schedules all reminders as local notifications from its copy of
  the plan, with Done and Postpone actions, and reschedules after every sync.
- The server sends push messages only to say "sync now", with no task data.
  It calls Apple's APNs and Google's FCM directly, not through a third-party
  push service such as Expo's push service.
- Helper alerts use email and browser notifications that say only "Something
  in <nickname>'s plan may need you" (helpers spec).

## Alternatives considered

- **Server-sent push for each reminder:** needs network, and puts task text
  through Apple and Google.
- **Expo push service:** simple, but routes device tokens through a US
  service for no gain.

## Consequences

iOS limits an app to 64 pending local notifications, so the phone schedules
the next ones in a rolling window and refreshes it on every sync and app open.
