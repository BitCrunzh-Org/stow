# 004 — Reminders, morning note and check-ins

**Design:** `specs/000-product/technical-design.md` §2 (User app and
Reminders rows), §6, §8, §10 phase 5; `docs/architecture.md` ("How data
flows" step 4, "Toolchain and libraries"); ADR-0003, ADR-0007, ADR-0008\
**Depends on:** slice 001 (planner, done), slice 002 (server, done), slice
003 (user app; T-5 and T-18 still open, see "Platform work")\
**Product specs:** `spec-views-and-reminders.md` (*Views*: "Reminders",
"Follow-up levels and check-ins"), `spec-tasks-and-replanning.md` (*Tasks*:
"Task fields", "Task types", "Task status and repetition", "Automatic
re-planning" — the keeps-sliding question)

## Goal

The phone reminds the user of tasks with local notifications that work
offline and carry the same Done and Postpone buttons as the app. The user
picks a follow-up level, which decides the morning note and the check-in
questions ("Did you go to the appointment?", "This one keeps sliding",
the end-of-day question). When this slice is done, the owner can rely on
Stow on his own phones for a day without opening the app to be reminded.

## In scope

- `shared/domain` and `shared/api`: the two reminder fields on a task
  ("remind before" for fixed-time tasks, "own reminder" time for tasks open
  for the day), reminder settings and the follow-up level, check-in answers.
- `server`: storing those fields and settings (migrations), sending them in
  the change feed, the actions for check-in answers, and keeping the
  planner's signals available to the phone.
- `shared/client`: pure reminder planning (which notifications, when, with
  what text) from the synced plan; the rolling window; check-in and morning
  note logic; handling a notification's Done or Postpone through the action
  queue.
- `shared/ui`: reminder fields on the task form, the reminder and follow-up
  settings, the check-in cards, permission explanations. Danish text.
- `apps/android`: `ReminderScheduler` with NotificationManager and
  AlarmManager exact alarms, notification channels, action buttons, boot
  and time-change receivers, the permission requests.
- `apps/ios`: `ReminderScheduler` with UNUserNotificationCenter
  (macOS only; after slice 003 T-18).
- Background sync so reminders follow plan changes made elsewhere (OQ-1 (c), ADR-0015). Push nudges come after the trial.

## Out of scope

- Helper alerts and the "If not done: tell the helper" path, "Alert helper
  if late", sending the keeps-sliding question to a helper: phase 6.
- The capacity review that uses the end-of-day answers: after the trial
  (design §2).
- SMS, haptic patterns per type, Control Center, widgets, a watch app
  (*Views* "Later", ADR-0011).
- Feedback button, consent screen, usage log: phase 7.
- Distribution to testers: trial gate (design §10).
- Workflow changes (`.github/`): owner-only.

## Privacy rules that apply (design §8)

1. **Data minimisation.** No location, contacts, health questions or
   analytics SDKs. The end-of-day answer is one of three words about the
   day's load, not a health question.
2. **Private tasks.** A private task's notification never shows its title,
   type or note on the lock screen: it reads "En privat opgave".
5. **No task text leaves the EU host** except to the user's own phone: no
   task text, title or time in any push payload (ADR-0008). Local
   notifications are built on the phone from the phone's copy.
6. **Logs** contain no task text, notes or emails.
7. **Third-party services** are EU-based or self-hostable; a new one is a
   `spec-change` (see OQ-1).

## Acceptance criteria

### Task reminder fields

- **AC-1** A fixed-time task has "Remind" with At the time (default), 5,
  15, 30 or 60 minutes before. A task open for the day has an optional own
  reminder time. Both are saved with `AddTask`/`EditTask`, stored on the
  server, sent in the change feed, and kept when the planner moves the
  task (a moved fixed-time task keeps its offset; an open task's own
  reminder keeps its clock time on the new day). *(Views "Reminders" table;
  Tasks "Task fields")*
- **AC-2** The task form (slice 003 AC-36, AC-48) shows these fields under
  "More"; "Only this time" can change the own reminder time for that time.
  *(Views "Adding a task")*

### Reminder settings and follow-up level

- **AC-3** Settings has a Reminders page: time of the daily bundle (default
  10:00), gentle repeats 0 to 3 (default 1), titles on the lock screen
  (default shown), sound (default sound, vibrate only, silent; default the
  default sound), and "let Anchored daily care through Focus / Do Not
  Disturb" (default off), and "remind me of tasks without a time" (default
  off, AC-4a). A Follow-up page offers None, Light (default) and
  Daily. These are kept on the server and follow the user to a new phone
  (as view settings, slice 003 AC-49). *(Views "Reminders", "Follow-up
  levels"; decided questions 3–6)*

### Planning the notifications (pure, `shared/client`)

- **AC-4** From the synced plan, the phone works out the notifications for
  the next 48 hours and schedules at most the first 50 (iOS allows 64
  pending, ADR-0008; the rest is room for the morning note and questions):
  - a fixed-time task: at its time minus its "remind before", Done and
    Postpone;
  - gentle repeats: 15 minutes after the reminder, up to the chosen number,
    never after the grace period has ended;
  - tasks open for the day: one notification at the bundle time, "3 ting i
    dag" (count of open-for-the-day tasks still Planned that day), Open;
  - an open task with its own reminder: at that time, Done and Postpone;
  - a birthday task: in the morning at the start of waking hours, Open.
  A task that is Done, Skipped, Missed, Waiting, Expired or Cancelled gets
  no notification. *(Views "Reminders" table)*
- **AC-4a** When "remind me of tasks without a time" is on, each task open
  for the day that is still Planned that day and has no own reminder also
  gets one notification of its own, with Done and Postpone, in a free
  30-minute slot of that day. A slot is free when no fixed-time task, busy
  time, the rest after them (the task's own `restAfter` and the busy block's
  `restAfter`, as the planner uses them), and no other of these
  notifications, takes it. Slots are given out from the daily bundle time
  onward, within waking hours, whatever the time is now, so a task keeps its
  slot through the day; a slot that has already passed is not scheduled
  again (no later slot is given instead), so a task normally rings once.
  Turning the setting on mid-day therefore only gives notifications to tasks
  whose slot is still ahead. The phone keeps no record of slots: when tasks
  change during the day, the slots are worked out again in the same way from
  the bundle time, so a task can ring a second time only when a change ahead
  of it (for example a new task with higher priority that day) pushes its
  slot later. Tasks with a higher task priority (High, Normal, Low) get the
  earlier slots; tasks of the same priority keep the planner's order. A task
  that finds no free slot that day gets no notification of its own (the
  bundle still counts it). Ids stay stable as in AC-8. The notification is
  only a reminder: the task stays open for the day, gets no time and is not
  moved, and the planner and the plan are not changed by it (owner,
  2026-12-22). *(Owner, 2026-12-22; OQ-4)*
- **AC-5** Apart from fixed-time tasks the user placed outside them, no
  notification falls outside waking hours: one that would is moved to the
  start of the next waking hours that day, or dropped if that is past its
  task's slot. *(Views "Waking hours")*
- **AC-6** A postponed reminder (`postponedTo`, slice 002) fires at the
  postponed time instead; gentle repeats count from there. A local snooze
  from Next's "Later today" (slice 003 AC-24) is honoured the same way.
  *(Views "Postpone")*
- **AC-7** The notification text follows the lock-screen rules: the task's
  title; a private task reads "En privat opgave"; with titles hidden every
  reminder reads "Stow: tid til en opgave". The note is never shown.
  *(Views "Lock screen"; design §6, §8.2)*
- **AC-8** Planning is deterministic for a given plan, settings, time zone
  and now; the same input gives the same notification list with stable ids,
  so rescheduling only changes what changed.

### Scheduling on the phone

- **AC-9** The phone reschedules after every sync that changed the plan,
  on app start, when the time zone or clock changes, after a reboot
  (Android), and when settings change. Reminders arrive with the app closed
  and offline. *(Views "Without network"; ADR-0008)*
- **AC-10** Android: one channel per kind (reminders, Anchored care,
  daily bundle and notes, questions); the Anchored care channel is the one
  that may pass Do Not Disturb when the user allows it. Exact alarms are
  used; on Android 14+ the app asks for the exact-alarm permission with a
  plain explanation, and falls back to inexact alarms (and says so in
  settings) if refused. Notification permission (Android 13+) is asked the
  first time a reminder is due to be scheduled, with an explanation first.
  *(Views "Getting through Focus modes", "Sound"; ADR-0008)*
- **AC-11** *(postponed, ADR-0017)* iPhone: the same with UNUserNotificationCenter; Anchored daily
  care uses the time-sensitive interruption level when the user allowed
  it; categories carry Done and Postpone. *(macOS; ADR-0008)*
- **AC-12** Sound follows the setting on both platforms (default, vibrate
  only, silent).

### Answering from a notification

- **AC-13** Done on a notification marks that occurrence done through the
  action queue (`MarkDone`), without opening the app, also offline; the
  notification and its gentle repeats go away. *(Views "Reminders")*
- **AC-14** Postpone on a notification offers 15 minutes, 30 minutes and
  1 hour (or, where the platform allows only fixed buttons, three
  buttons) and sends `PostponeReminder` for a fixed-time task; for an open
  task's own reminder it is a local snooze as in Next. Re-planning waits
  until the grace period after the postponed time. *(Views "Postpone";
  decided question 2)*
- **AC-15** Tapping a reminder opens the app on that task's sheet; tapping
  the daily bundle opens Today; tapping the morning note opens Week.

### Morning note and check-ins

- **AC-16** Morning note at the start of waking hours, one notification:
  moved tasks since the last note, tasks new on the waiting list, and
  today's count ("2 opgaver er flyttet. 1 venter på plads. 5 i dag.").
  Light sends it only when something moved or entered the waiting list;
  Daily every morning; None never. It is built on the phone from the moves
  and signals in the synced plan. *(Views "Morning note")*
- **AC-17** "Did you go to the appointment?" — the morning after an
  Anchored appointment ended Missed, the app asks once ("Var du til
  <titel>?" Yes / No). At Light and Daily it is also a notification at the
  start of waking hours; at None it shows quietly in Today only. Yes marks
  it done late (`MarkDone`, within the late-marking days). No follows the
  task's If not done: "Suggest a follow-up task" offers a ready movable
  task "Ny tid: <titel>" (one tap adds it with `AddTask`); "Nothing" just
  closes; "Tell the helper" behaves as Nothing until phase 6. Answers are
  recorded so the question never comes back. *(Tasks "Task types",
  "Task status and repetition"; Views "Follow-up levels")*
- **AC-18** "This one keeps sliding" — when the planner's `KEEPS_SLIDING`
  signal reaches the phone, the app asks once: "Den her bliver ved med at
  glide. Behold, gør mindre eller lad gå?" Keep closes; Make smaller opens
  the edit form with lower energy and the title ready to rename; Let it go
  deletes this occurrence (`MarkSkipped`, or `DeleteTask` for a one-off
  task after confirmation). At None the question is not shown to the user
  (it goes to a helper in phase 6). *(Tasks "Automatic re-planning";
  Views "Follow-up levels")*
- **AC-19** End-of-day question at Daily only, an hour before waking hours
  end: "Hvordan føltes i dag i forhold til planen?" Lettere / Som planlagt /
  Tungere. One tap answers; it can be ignored. The answer is sent with a
  new action and stored per day on the server; it is not shown to helpers
  in this slice. *(Views "End-of-day question"; decided question 8)*
- **AC-20** Every question can be dismissed without an answer and is never
  asked twice, on any of the user's phones (answers and dismissals are
  stored on the server). *(Views "Follow-up levels")*

### Keeping reminders in step

- **AC-21** Plan changes made elsewhere (another phone, later the helper,
  the server's scheduled re-planning) reach the phone's reminders without
  the user opening the app, within about 15–30 minutes on Android (periodic WorkManager sync) and when
  iOS runs background app refresh on iPhone; and at once when the app opens,
  comes to the foreground or gets the network back (OQ-1 (c), ADR-0015).
- **AC-22** A notification never fires for a task the phone already knows
  is done, moved or deleted: rescheduling cancels stale ones, and a
  notification whose occurrence changed since it was scheduled is dropped
  when it fires if the platform allows a check (Android).

### Quality

- **AC-23** All new texts are in Compose resources (Danish), plain and
  blame-free; every new control has a screen-reader label (slice 003
  AC-42, AC-43).
- **AC-24** Scan tests stay green: no task text in logs, no analytics or
  crash SDKs, and no push payload with task data (slice 003 AC-45; design
  §8.5).
- **AC-25** *manual* — On both phones: a fixed-time reminder with Done and
  Postpone from the lock screen, offline; the daily bundle; a private task's
  neutral text; titles hidden; the morning note; the appointment question.
  Written walk-through in `specs/004-reminders/walkthrough.md`.

## Platform work

- iOS (AC-11 and the iOS half of AC-9, AC-12 to AC-15) needs slice 003
  T-18 (iOS shell) and runs on macOS only.
- The Android parts run in CI (Android SDK) and on the owner's phone.

## Open questions

Each is a GitHub issue labelled `spec-question`. Recommended answers are
marked; nothing is built on an open question.

- **OQ-1 How do plan changes made elsewhere reach the phone's reminders?** (#132)
  ADR-0008 chose content-free push via APNs (Pushy) and FCM. FCM on Android
  needs Google's Firebase SDK and a `google-services.json`, which slice 003
  AC-45's scan forbids, and APNs needs the Apple Developer account (design
  §11). Options: (a) no push in the trial: sync on app open, on foreground,
  when the network returns, and a periodic background sync (Android
  WorkManager about every 15–30 minutes; iOS background app refresh, which
  iOS schedules as it likes) — a change made elsewhere reaches reminders
  within that time; (b) as ADR-0008: APNs + FCM nudges (adds the Firebase
  SDK on Android as a new ADR and scan exception, Apple key on the server);
  (c) (a) now, and (b) after the trial. **Recommended: (c).** For the trial
  most changes are made on the same phone, and server re-planning moves
  only undone tasks, whose reminders have passed.
  **Answered 2026-12-22: (c)** — background sync in the trial, push after
  it (ADR-0015, Proposed in this PR).
- **OQ-2 Where do the end-of-day answers live, and who may see them?** (#133)
  Options: (a) on the server per day, user only, kept for the capacity
  review; (b) on the phone only; (c) not stored, only counted. **Recommended:
  (a)**, so they survive a new phone and are ready for the review; shown to
  a helper only if a later spec says so. **Proposed default: (a)** —
  approving this spec accepts it.
- **OQ-3 How many gentle repeats for Anchored care such as medicine?** (#134) The
  *Views* table gives one setting for all. Options: (a) one setting for all
  tasks (default 1); (b) a separate setting for Anchored tasks (default 2);
  (c) per task. **Recommended: (a)** for the trial. **Proposed default: (a)** —
  approving this spec accepts it.
- **OQ-4 How do reminders for tasks without a time work?** (#143) The owner asked
  (2026-12-22) that the user can turn on notifications for tasks without a
  time on the day they are planned, in time slots not taken by other tasks
  or busy time, ordered by priority. Asked by card: one setting for all
  (recommended), per task, or both. The details in AC-4a are **proposed
  defaults** — approving this spec accepts them: off by default; slots
  from the bundle time onward so the morning stays quiet; rest after a
  fixed-time task or busy time counts as taken; no slot left = only the
  bundle; the bundle stays.
  **Answered 2026-12-22 (card): one setting for all** tasks without a time.
  **Changed 2026-12-22 (proposed default):** slots are handed out
  regardless of the time now, and passed ones are dropped, so a task's
  slot does not move to the next free one at every sync and ring again.
- **OQ-5 Are the morning note and the questions notifications?** (#180)
  AC-16, AC-17 and AC-19 describe notifications, but no task planned them.
  **Answered 2026-12-23 (card): yes, add them now** for the first trial
  (task T-13a). **Proposed defaults** — approving this spec accepts them:
  - the morning note (AC-16) and the appointment question (AC-17) come at
    the start of waking hours, the end-of-day question (AC-19) an hour
    before waking hours end, following the follow-up level as those ACs say;
  - they are ordinary planned notifications (new kinds in `planReminders`,
    stable ids per day, AC-8), so they are rescheduled and dropped like the
    others; one morning notification holds the note, and each question is
    its own notification;
  - the morning note goes to the "daily bundle and notes" channel, the
    questions to the "questions" channel (AC-10); titles follow AC-7 (a
    private task's question reads "En privat opgave"; with titles hidden,
    "Stow: et spørgsmål");
  - the notifications have only Open: tapping the morning note opens Week
    (AC-15), tapping a question opens Today, where the question's card is
    answered; a question answered or dismissed in the app removes its
    notification;
  - "This one keeps sliding" (AC-18) stays a card in Today only.
