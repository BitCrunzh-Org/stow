# 004 — Plan

## Modules

```
shared/domain  app.stow.domain   Task gains remindBefore and ownReminder; ReminderSettings, FollowUpLevel, DayFeeling
shared/api     app.stow.api      DTO fields with defaults (old JSON still parses); ReminderSettingsDto; check-in actions
server         app.stow.server   migrations, storing and feeding the new fields and settings, check-in actions
shared/client  app.stow.client   reminders/ (pure planning), checkins/, ReminderScheduler interface, background sync hook
shared/ui      app.stow.ui       task form fields, Reminders and Follow-up settings pages, check-in cards, permission screens
apps/android   app.stow.android  AndroidReminderScheduler, receivers, channels, WorkManager sync (ADR-0015)
apps/ios       Xcode project     IosReminderScheduler (macOS, after slice 003 T-18)
```

### Libraries

- Android: platform `NotificationManager`, `AlarmManager`, `BroadcastReceiver`
  (in the Android SDK, covered by ADR-0008). Periodic background sync needs
  `androidx.work:work-runtime` (WorkManager, Apache-2.0), which is **not** in
  the architecture table before this slice; OQ-1 was answered (c), so this
  spec-change PR adds ADR-0015 (Proposed) and the table row.
- iOS: `UserNotifications` and `BackgroundTasks` frameworks (platform).
- No push library in this slice (ADR-0015).

## Domain and API (`shared/domain`, `shared/api`)

| Type | Fields | AC |
| --- | --- | --- |
| `RemindBefore` | `AT_TIME, MIN_5, MIN_15, MIN_30, MIN_60` | AC-1 |
| `Task` | `+ remindBefore: RemindBefore = AT_TIME`, `+ ownReminder: LocalTime? = null` (open for the day only; validated) | AC-1 |
| `OccurrenceOverrides` | `+ ownReminder` | AC-2 |
| `ReminderSettings` | `bundleTime = 10:00`, `gentleRepeats = 1 (0..3)`, `showTitles = true`, `sound = DEFAULT`, `anchoredThroughFocus = false`, `followUp = LIGHT`, `openTaskReminders = false` (AC-4a) | AC-3 |
| `CheckIn` | `kind (APPOINTMENT, KEEPS_SLIDING, DAY_FEELING)`, `taskId?`, `date`, `answer?`, `dismissed` | AC-17 … AC-20 |
| Actions | `UpdateReminderSettings(settings)`, `AnswerCheckIn(kind, taskId?, date, answer?)` (answer null = dismissed) | AC-3, AC-17 … AC-20 |

All new DTO fields have defaults so a phone on the slice 003 build still
parses the feed. The change feed carries reminder settings and check-in
answers like view settings (slice 003 AC-49).

## Server

- Migrations: `V6__task_reminders.sql` (two task columns, one override
  column), `V7__reminder_settings_and_checkins.sql` (settings table like
  `view_settings`, `check_ins` table keyed by account, kind, task, date).
- Actions validated in `ActionBatch`; `AnswerCheckIn` is idempotent per key.
- Signals (`SignalRows`) are already stored; the feed sends `KEEPS_SLIDING`
  and the moves since the cursor, which the morning note needs.

## Client (`shared/client`)

| File | What | AC |
| --- | --- | --- |
| `reminders/ReminderPlan.kt` | pure `planReminders(plan, settings, viewPrefs, snoozes, zone, now): List<PlannedNotification>` | AC-4 … AC-8 |
| `reminders/PlannedNotification.kt` | `id` (stable hash of occurrence + kind + index), `at`, `kind`, `channel`, `title text key`, `actions`, `occurrenceId?` | AC-7, AC-8 |
| `reminders/ReminderScheduler.kt` | interface: `replace(list)`, `cancelAll()`; platform `actual`s in the apps | AC-9 |
| `reminders/ReminderSync.kt` | listens to plan, settings, zone and clock changes, calls `planReminders` and `replace` | AC-9, AC-22 |
| `reminders/NotificationAnswers.kt` | Done / Postpone / Snooze from a notification into the action queue | AC-13, AC-14 |
| `checkins/CheckIns.kt` | pure: which questions are due for a date and level, from occurrences, signals and stored answers | AC-16 … AC-20 |
| `checkins/MorningNote.kt` | pure: the note's counts since the last note | AC-16 |

Notification texts are formatted in `shared/ui` from resource keys (the
client stays free of text); Android and iOS shells call a small
`NotificationText` helper from `shared/ui`.

## UI (`shared/ui`)

- Task form: Remind / own reminder under More (AC-1, AC-2).
- Settings: Reminders and Follow-up pages as new tabs (AC-3, AC-10 fallback note).
- Check-in cards in Today (AC-17 … AC-19) and a check-in screen opened from
  a notification.
- Permission explanation screens (AC-10).

## Test strategy

- Pure planning and check-in logic: `shared/client` common tests (sandbox).
- Server: integration tests with MariaDB (sandbox with a DB, CI).
- Screens: Compose JVM tests (sandbox, `--offline`).
- Android scheduler and receivers: Android unit tests with fakes (CI);
  real delivery: manual walk-through (AC-25).
- iOS scheduler: macOS only.
