# 004 — Tasks

Each task is one PR (aim for under ~400 changed lines). Test-writer first,
then implementer. **Runs in**: *sandbox*, *CI*, *macOS*, *manual* as in
slice 003. Tasks marked **needs OQ-n** wait for that answer.

### Domain, API and server

- [x] **T-1 Reminder fields on tasks** — `RemindBefore`, `Task.remindBefore`,
      `Task.ownReminder` (open for the day only), override field; DTOs with
      defaults; planner keeps them on moves; server migration `V6`, actions
      and feed. *(AC-1)* — runs in: sandbox (with a DB), CI
- [x] **T-2 Reminder settings and follow-up level on the server** —
      `ReminderSettings`, `UpdateReminderSettings`, table, feed, defaults for
      new and existing accounts (migration `V7`, part 1). *(AC-3)* — runs
      in: sandbox (with a DB), CI
- [x] **T-3 Check-in answers on the server** — `CheckIn`, `AnswerCheckIn`
      (idempotent per key), table (migration `V7`, part 2), feed; the feed
      sends `KEEPS_SLIDING` signals to the phone. *(AC-17 … AC-20)* —
      **needs OQ-2** — runs in: sandbox (with a DB), CI
- [x] **T-4 Client store and sync for the new data** — Stow.sq columns and
      tables for reminder fields, reminder settings, check-ins and signals;
      `applyFeed`; `LocalApply` for the new actions. *(AC-1, AC-3, AC-20)* —
      runs in: sandbox
- [x] **T-4a Setting for reminders of tasks without a time** —
      `ReminderSettings.openTaskReminders` (default false), DTO field with
      default, server migration `V9`, client store; depends on T-4. *(AC-3, AC-4a)* —
      runs in: sandbox (with a DB), CI

### Planning the notifications

- [x] **T-5 Reminder planning** — `planReminders` for fixed-time, gentle
      repeats, daily bundle, own reminders, birthdays; status filter;
      48 h / 50 cap; stable ids. *(AC-4, AC-8)* — runs in:
      sandbox
- [x] **T-6 Waking hours, postpone and snooze in planning** — *(AC-5, AC-6)*
      — runs in: sandbox
- [x] **T-6a Reminders for tasks without a time in planning** — free
      30-minute slots from the bundle time, by priority, inside waking
      hours, stable ids. *(AC-4a, AC-5, AC-8)* — runs in:
      sandbox
- [x] **T-6b Keep each task-without-time reminder in its slot** — hand
      out slots regardless of `now`, drop passed ones; a test pins the
      order to the planner's `placementOrder`. *(AC-4a, AC-8)* — runs in:
      sandbox
- [x] **T-7 Notification text** — lock-screen rules, private text, hidden
      titles, `NotificationText` in `shared/ui` from resources. *(AC-7,
      AC-23)* — runs in: sandbox
- [x] **T-8 ReminderSync and NotificationAnswers** — reschedule triggers,
      stale cancel; Done/Postpone/Snooze into the queue. *(AC-9, AC-13,
      AC-14, AC-22)* — runs in: sandbox

### Check-ins

- [x] **T-9 Morning note and check-in logic** — `MorningNote`, `CheckIns`
      by follow-up level. *(AC-16 … AC-20)* — runs in: sandbox
- [x] **T-10 Check-in cards and screens** — Today cards, the appointment
      question with the follow-up task offer, keeps sliding (Keep, Make
      smaller, Let it go), end-of-day question. *(AC-17 … AC-19, AC-23)* —
      runs in: sandbox

### Screens

- [x] **T-11 Reminder fields in the task form** *(AC-2, AC-23)* — runs in:
      sandbox
- [x] **T-12 Reminders and Follow-up settings pages** *(AC-3, AC-10
      fallback note, AC-23)* — runs in: sandbox

### Platforms

- [x] **T-13 Android scheduler** — `AndroidReminderScheduler`, channels,
      exact alarms with fallback, permission flow, action receiver, boot
      and time-change receivers, sound, Do Not Disturb channel. *(AC-9 …
      AC-15, AC-22)* — runs in: CI
- [x] **T-13a Morning note and question notifications** — new
      notification kinds for the morning note, the appointment question and
      the end-of-day question in `planReminders`; Android channels, Open
      only, tap opens Week (note) or Today (question). *(AC-8, AC-15 …
      AC-17, AC-19; OQ-5 #180)* — runs in: sandbox, CI
- [ ] **T-14 Background sync** — sync on foreground and network return;
      periodic WorkManager sync on Android (network constraint, about every
      15–30 minutes) that reschedules reminders; iOS background refresh
      hook. *(AC-21)* — needs ADR-0015 accepted — runs in: CI (Android),
      macOS (iOS)
- [ ] **T-15 iOS scheduler** — *postponed (ADR-0017)* — — `IosReminderScheduler`, categories,
      time-sensitive level, background refresh. *(AC-11 … AC-15)* — needs
      slice 003 T-18 — runs in: macOS

### Checks and walk-through

- [x] **T-16 Scan and accessibility checks** — extend slice 003 scans to
      the new code (no task text in logs or push payloads, labels on new
      controls). *(AC-23, AC-24)* — runs in: sandbox, CI
- [x] **T-17 Walk-through** — `specs/004-reminders/walkthrough.md`; the
      owner runs it on both phones. *(AC-25)* — *manual*
