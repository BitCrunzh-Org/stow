# 003 — User app: phone views and client sync

**Design:** `specs/000-product/technical-design.md` §2 (User app row), §3, §6, §8, §9, §10 phases 3 (client half of sync) and 4; `docs/architecture.md` ("Repository layout", "How data flows", "Toolchain and libraries"); ADR-0003, ADR-0006, ADR-0007, ADR-0008, ADR-0009, ADR-0013; ADR-0014 (Proposed in this slice)\
**Depends on:** slice 001 (planner core, done), slice 002 (server, done)\
**Product specs:** `spec-views-and-reminders.md` (*Views*), `spec-tasks-and-replanning.md` (*Tasks*), `spec-helpers.md` (*Helpers*, only for what must be left ready)

## Goal

Build the Stow phone app for iPhone and Android from one Compose
Multiplatform UI, with an offline copy of the user's plan that syncs with
the slice 002 server. When this slice is done, the owner can sign in on his
own phones, set up a plan, and use Next, Today, Week, the waiting and expired
lists, the task sheets and the settings, online and offline. Reminders come
in the next slice.

## In scope

- `shared/client`: the sync engine (action queue up, change feed down), the
  Ktor client for the slice 002 API, the SQLDelight store, the session and
  token store, and the pure view logic (which task is next, Today groups,
  Week rows, lists, filters) that the screens show.
- `shared/ui`: Compose Multiplatform screens, theme, navigation, Danish
  strings in Compose resources.
- `apps/android`: Android app shell (Android Gradle Plugin, ADR-0013).
- `apps/ios`: Xcode project that wraps the shared framework (ADR-0003).
- `shared/api`, `shared/planner` and `server` changes the app needs: the
  request and response types move to `shared/api` (done, T-2); sign-in
  link files and a `/sign-in` page (OQ-1); a "postpone to another day"
  action (OQ-2); per-occurrence edits (OQ-4); view settings on the server
  (OQ-7); a title and Private on busy time (OQ-12).
- ADR-0014 (Accepted 2026-12-12): test-only JVM targets and an Android
  build switch (OQ-10).

## Out of scope

- Reminders and notifications, the morning note, follow-up levels and
  check-ins ("Did you go to the appointment?", "This one keeps sliding",
  end-of-day question), push nudges and background sync, lock-screen text,
  Focus modes and Do Not Disturb, sound: phase 5 (*Views* "Reminders",
  "Follow-up levels and check-ins"; ADR-0008).
- Helpers: invitations, permissions, the helper web app, helper alerts, and
  the two helper fields on a task ("Alert helper if late", "If not done:
  tell the helper"), which keep their type default until phase 6.
- Feedback button, consent screen, usage log, account deletion, data export:
  phase 7 (design §2 "Trial support", §10).
- Subtasks and completion statistics: a later slice (as in slice 002).
- Widgets, Watch app, print, simplified visual mode, user app on web (*Views*
  "Later"; design §2).
- Distribution to testers (TestFlight external testing, the APK download
  link): blocked by the trial gate (design §10, §9; ADR-0013).
- Workflow changes (`.github/`): owner-only. The tasks list what is needed.

## Privacy rules that apply (design §8)

1. **Data minimisation.** Accounts hold email and nickname only. No diagnosis,
   health questions, location, contacts or analytics SDKs.
5. **No task text leaves the EU host** except to the user's own phone: not in
   push payloads, emails, logs, error reports or third-party services.
6. **Logs** contain no task text, notes or emails.
7. **Third-party services** are EU-based or self-hostable. Adding a new
   external service is a `spec-change`.
8. **Secrets** never go in the repository.

Rules 2, 3 and 4 (private tasks towards helpers, server-side permissions,
helpers never granting themselves anything) apply from phase 6. This slice
keeps Private as a task field and sends it to the server unchanged. Busy
time also gets a title and Private (AC-50); a private busy block's title is
private content under rule 2 from phase 6 on.

For the phone, rule 5 also means: the local plan and the session token are
kept out of cloud backups (AC-44), because a backup would copy task text to
Apple's or Google's servers.

## Trial gate

No build from this slice goes to testers. TestFlight external testing and
the Android APK download link wait until the owner has used the app himself
and recorded the result in `specs/trial-readiness.md` (design §10;
ADR-0013). Agents never fill in that file. CI may build and keep APKs and
iOS builds as private artifacts; that is not distribution.

## Acceptance criteria

"Now" in the app is the phone's clock in the plan's time zone (AC-19).
*Manual* means checked by the owner on a real iPhone and a real Android
phone (ADR-0013 "Consequences"). The owner answered OQ-1 to OQ-12 on
2026-12-12; ACs cite the answer as "OQ-n (a)" with its issue.

### Build and app shells

- **AC-1** `./gradlew check` builds and tests `shared/client` and
  `shared/ui`: common tests on the JVM, and Compose screen tests on the JVM.
  Where the Android SDK is present (CI), it also runs the Android unit tests
  and builds the Android debug app. Where it is not (the agent sandbox), the
  Android parts are left out and every other check still runs.
  *(ADR-0013 "Consequences"; ADR-0014, OQ-10 (a) #79)*
- **AC-2** `apps/android` builds a debug APK in CI with minimum SDK 26 and
  the newest stable target SDK, and starts on the sign-in screen, or on the
  start view when a session is stored. *Manual:* installs and starts on a
  real Android phone. *(ADR-0013)*
- **AC-3** `apps/ios` is an Xcode project that wraps the shared framework
  and builds for the iOS simulator and a device on macOS. It starts like
  AC-2. *Manual:* runs on a real iPhone. *(ADR-0003; ADR-0002
  "Consequences")*
- **AC-4** `shared/client` and `shared/ui` depend only on `shared/domain`,
  `shared/planner`, `shared/api` and libraries in the architecture table (or
  small Apache-2.0/MIT helpers that send nothing to third parties). Nothing
  in `shared/*` depends on `server` or `apps/*`. *(CLAUDE.md "Architecture
  rules"; architecture "Toolchain and libraries")*

### Sign-in and account

- **AC-5** The sign-in screen takes an email address and calls
  `POST /auth/link`. On `202` it shows one fixed "Check your mail" text,
  the same for every address. `400`, `429` and `503` each get a plain
  Danish sentence (wrong address, too many tries, try again later). Nothing
  on screen tells whether the address has an account. *(ADR-0009; slice 002
  AC-5, AC-9)*
- **AC-6** The user can paste the sign-in link from the email, or just its
  token, into the app. The app calls `POST /auth/session` with the token.
  On `400 nickname_required` it asks for a nickname (at most 40 characters)
  and sends the same token again with it; on `400 invalid_nickname` it asks
  again; on `401 invalid_token` it says the link has expired or been used
  and offers to send a new one. *(ADR-0009; slice 002 AC-6, AC-7)*
- **AC-7** Tapping the emailed link (`<base>/sign-in?token=…`) on a phone
  with the app installed opens the app and signs in as in AC-6, through iOS
  universal links and Android App Links. On a device without the app, the
  link opens a short server page that says to open the link on the phone or
  paste it into the app, and shows nothing about the account. *Manual* on
  both phones. *(ADR-0009; OQ-1 (a) #70)*
- **AC-8** The session token is kept only in the iOS Keychain (this device
  only, readable after first unlock) or in storage encrypted with a key in
  the Android Keystore. It is never written to the SQLite store, a log or a
  backup, and it is sent as a bearer token on every `/api` call.
  *(ADR-0009; design §8.5, §8.8)*
- **AC-9** When the server answers `401` to an `/api` call, the app shows
  the sign-in screen again and keeps the local plan and the unsent actions.
  If the next sign-in is for the same account, sync carries on; if it is
  for another account, the local plan, the queue and the notices are
  deleted before anything is shown. Signing out in settings calls
  `POST /auth/sign-out` (or skips it when offline), and deletes the token,
  the local plan, the queue and the notices. *(ADR-0009; slice 002 AC-8;
  design §8.1)*
- **AC-10** Settings show the account's email and nickname (`GET /api/me`)
  and let the user change the nickname (`PATCH /api/me`). *(slice 002
  AC-10; design §8.1)*

### First start

- **AC-11** After the first sign-in, if the plan has no plan settings yet,
  the app runs a short setup before any other screen: the day limits
  (energy points and number of tasks, prefilled with the *Tasks* example of
  8 and 6, the same for every weekday), then "Do you go to school or work?
  Which days and hours?", which can be skipped. If the user gives days and
  hours, one more step asks how tiring it is (1 to 6 energy points,
  prefilled with 4) and how much rest is needed after it (none, 30, 60 or
  90 minutes, prefilled with 60); both can be changed later in plan
  settings. It then sends one
  `UpdatePlanSettings` with those answers, the domain defaults
  (`UserSettings.DEFAULT`) and the phone's IANA time zone. The app sends no
  other action before it. *(Tasks: "Daily capacity and day load" — Setting
  it, "Busy time" — Setup asks once; slice 002 AC-17, T-7a)*

### Offline copy and sync

- **AC-12** The app keeps the user's tasks, occurrences, moves, plan
  settings and the feed cursor in SQLite through SQLDelight. Closing and
  reopening the app without network shows the same plan. *(ADR-0007;
  Views "Without network")*
- **AC-13** Every change the user makes becomes an `Action` from
  `app.stow.api` with a new, unique `clientActionId`, is stored in a
  persistent queue first, and shows in every view at once, with or without
  network. New tasks get their id on the phone, so they can be added
  offline. *(ADR-0007; architecture "How data flows" 2)*
- **AC-14** When online, the app sends the queue in the order the actions
  were made to `POST /api/actions`, at most 500 per request. After a
  network error, a timeout or a `5xx`, it sends the same actions with the
  same ids again, waiting longer each time (up to 5 minutes), so the server
  applies each action once. A `413` splits the batch. A `401` stops sending
  (AC-9). The queue survives an app restart. *(ADR-0007; slice 002 AC-14)*
- **AC-15** After each send, and on app start, on coming to the
  foreground, on pull-to-refresh, when the network comes back, and every 5
  minutes while the app is open, the app pulls `GET /api/changes` with its
  cursor and stores the tasks, occurrences, moves, settings, tombstones and
  the new cursor in one transaction. Without a cursor it pulls the full
  plan. On `400 invalid_cursor` it replaces its copy with the full plan.
  *(ADR-0007; slice 002 AC-19)*
- **AC-16** The server wins. After a pull, the views show the server's plan
  with only the still-unsent actions applied on top. An action the server
  rejects leaves the queue, its effect disappears from the views, and the
  app shows one dismissible notice in plain Danish words for its
  `RejectReason` (`TASK_NOT_FOUND`, `ANCHORED`, `TOO_LATE`,
  `NOT_APPLICABLE`), naming the task. *(ADR-0007 "Conflicts"; slice 002
  AC-16)*
- **AC-17** While actions wait to be sent for more than 1 minute, or the
  last successful pull is more than 15 minutes old, one quiet line at the
  top of the view says so ("Not synced since 14:05 · 3 changes waiting").
  Otherwise nothing about sync is shown. *(Views: "As little as possible on
  screen"; OQ-9 (a) #78)*
- **AC-18** The phone does not re-plan on its own. Offline, it shows the
  last synced plan with the user's own changes on top; a task whose slot
  passed stays where it was until the server's re-plan arrives. The only
  planner runs on the phone are the push preview and the push itself
  (AC-28) and the day load (AC-27). *(ADR-0006; Tasks "When a task is
  re-planned" — re-planning runs on the server; OQ-8 (a) #77)*
- **AC-19** On start and on coming to the foreground, if the phone's time
  zone differs from the plan settings' zone, the app sends
  `UpdatePlanSettings` with the phone's IANA zone. Views work out "now" in
  the plan settings' zone. *(slice 002 AC-17; ADR-0006 "Consequences")*
- **AC-20** After every pull that changed something, and after every local
  change, the client tells registered plan listeners, with the new plan. In
  this slice nothing but the views listens; phase 5 hangs the
  `ReminderScheduler` on it. *(architecture "How data flows" 4; ADR-0008)*

### Navigation

- **AC-21** A bottom bar holds Next, Today and Week; a plus button adds a
  task; a settings button sits in the top corner. The app opens on the
  start view the user picked (default Next). The user can hide Today, Week
  or both; with only Next left, the bottom bar is gone. *(Views:
  "Navigation"; decided question 1)*

### Next task view

- **AC-22** Next shows one task: the fixed-time task due now or within 30
  minutes, or past its time (or postponed time) and still in its grace
  period; else the open-for-the-day task with the highest priority, then in
  planned order; else the next fixed-time task later today, with its time.
  It shows the title in large text, when it is due ("08:00" or "Today"),
  the anchor icon on Anchored tasks, and, when turned on, energy and a
  "Then: <next task>" line. *(Views: "Next task view" — What it shows,
  Which task is next)*
- **AC-23** Done marks the task done and the next one slides in. With
  nothing left today, the view says "Nothing more today" with a calm image,
  and a count such as "5 done today" when that detail is on. *(Views:
  "Next task view" — Buttons, When nothing is left)*
- **AC-24** Postpone (Udsæt) opens three choices. **Later today**: 15
  minutes, 30 minutes or 1 hour (`PostponeReminder`, the task keeps its
  slot), or a time the user picks (`MoveByHand` to today at that time).
  **Another day**: sends `PostponeToAnotherDay` and Stow re-plans this
  time of the task at once, starting tomorrow (AC-47); not offered for
  Anchored tasks. For a task that repeats every day, this choice reads
  **Skip today** and sends `MarkSkipped`, because tomorrow's repeat covers
  it (OQ-15 (b) #96).
  **Skip this time**: `MarkSkipped`. Anchored tasks offer only the 15, 30
  and 60 minute choices and Skip. For a task open for the day, Later today
  keeps it out of Next until the chosen time, on this phone only.
  *(Views: "Next task view" — Buttons; "Reminders" — Postpone; slice 002
  AC-15; OQ-2 (a) #71, OQ-3 (a) #72)*

### Today view

- **AC-25** The list groups today's tasks, top to bottom, as Earlier
  ("Tidligere", AC-25a), Now and later ("Nu og senere": every other task with
  a time today, including the one happening now, in time order), Any time today
  (priority, then planned order) and Done, folded with a count such as
  "Done (4)". A folded group shows that it can be opened (an arrow next to
  its heading) and opens or closes on a tap, so its tasks can be seen. Each
  row has a round tick that marks it done; swiping a row shows Postpone
  (AC-24). Today shows only today's tasks; earlier days are opened with the
  arrows of AC-40. The group names "Tidligere" and "Nu og senere" were chosen
  by the owner on 2026-12-22. *(Views: "Today view" — List; owner's feedback
  2026-12-22 and 2026-12-25)*
- **AC-25a** Tidligere holds today's tasks that are not marked and whose time
  is over, so the user can find what was missed and catch up:
  - a task comes there when its time and its duration have passed. Until then
    it is happening now and stays in Nu og senere. When its reminder is
    postponed, the postponed time counts instead;
  - the group shows as "Tidligere (n)" at the top, folded each time Today
    opens, so it tells only how many there are and neither blames nor
    reminds the user of what was forgotten. A tap opens it, with the tasks in
    time order. The heading is in the calm colours of the other groups, with
    no warning colour or mark. The group is hidden when empty;
  - a card has the tick, "Spring over" and, when the task is not Anchored,
    Move (AC-29a). A tick taken back puts the task in Tidligere again;
  - by default a task stays here until the day ends, and Stow then re-plans
    the movable ones to later days (AC-41a). One that must be done
    today, or any movable task with "Flyt den samme dag", leaves Tidligere
    when Stow gives it a new time;
  - tasks without a time stay in Any time today, and tasks from earlier days
    are never here (AC-40).

  *(Owner 2026-12-25; Tasks "Automatic re-planning")*
- **AC-26** A switch at the top changes between list (default) and
  calendar; the calendar can be turned off in settings. The calendar is a
  timeline of today's waking hours with busy time as grey blocks, their
  rest time shaded, fixed-time tasks at their time and tasks open for the
  day in a strip at the top. Tapping an empty slot opens the add sheet with
  that day and time filled in. *(Views: "Today view" — Calendar)*
- **AC-27** When the Day load detail is on, a thin bar under the date shows
  the day as room left, full or over, worked out by `Planner.dayLoad` on
  the local copy. *(Views: "Today view" — Load; Tasks "Daily capacity and
  day load" — Load levels)*
- **AC-28** "Push the rest of today" sits at the bottom of list and
  calendar and is hidden when no Planned task left today can move. Tapping
  it shows one screen that says what will happen, such as "4 tasks move to
  later days. Medicine at 20:00 and the dentist stay.", with Confirm and
  Cancel. Online, the app first sends its queue and shows the server's
  `GET /api/push-preview`; offline, or when the server does not answer
  within 3 seconds, it shows `Planner.previewPushRestOfDay` on the local
  copy. Confirm sends `PushRestOfToday` for today and the views show the
  result at once. *(Tasks: "Push the rest of the day" steps 1–4; design
  §3; ADR-0006)*
- **AC-29** After a push, one Undo brings every pushed task back, for as
  long as it is the same day: if the push has not been sent yet it is
  taken out of the queue; if it has, the app sends `UndoMoves` with the
  ids of that push's moves. *(Tasks: "Push the rest of the day" step 5)*

- **AC-29a** In Today, in Week and in a day opened from Week, each task
  sits on a card of its own that clearly looks like something to tap. A tap
  opens the task sheet. On the card itself:
  - a round tick marks the task done, with the Undo of AC-39;
  - a Move button opens "Flyt til …" (the day choice of AC-31), and nothing
    moves before a day is chosen;
  - an Anchored task has the tick only.

  A done task has no Move button, and its tick is shown as in AC-39a. The
  tick and the Move button are at least 48 dp, stand apart from each other,
  and name the task for a screen reader.
  Swiping in Today (AC-24) and dragging in Week (AC-31) work as before.
  *(Owner 2026-12-25)*

### Week view

- **AC-30** The week view shows today and the next 6 days, one row per day,
  with its name, the number of tasks and the load level (each as its detail
  switch says), and birthdays by name. Days are clearly separated from
  each other, and a day's heading line looks clearly different from its
  task titles (for example a tinted heading band in bold, with the tasks
  below it in regular text). Tapping a day opens that day in the Today
  layout. *(Views: "Week view"; Tasks "Daily capacity and day load" —
  Where it shows)*
- **AC-31** Dragging a task to another day moves it by hand
  (`MoveByHand`), also over the day's capacity. An Anchored task resists:
  the app asks whether to unanchor it first; yes sends `Unanchor` and then
  the move, no leaves it. *(Views: "Week view" — Dragging; Tasks "Anchor
  icon", "Manual moves")*
- **AC-32** A line such as "Waiting (2)" at the bottom opens the waiting
  list and is hidden when it is empty. The list shows each task and since
  when it has waited. From there the user can place a task on a day
  (`MoveByHand`) or let it go (`MarkSkipped`). *(Views: "Week view" —
  Waiting list; Tasks "Waiting list")*
- **AC-33** A line such as "Expired (3)" below it opens the list of
  expired tasks and is hidden when it is empty. Each entry shows why it is
  there (Done by passed; cancelled, next one is on <day>; cancelled because
  the next repeat arrived) and its date. The list can be filtered by type,
  priority, reason and date. It holds only entries from the last 30 days;
  older ones drop off by themselves and keep their status for history.
  From there the user can re-plan an Expired entry by hand
  (`ReplanExpired`); a Cancelled repeat is shown for information only,
  since the next repeat covers it. There is no "Let it go". *(Views: "Week view" — Expired list; Tasks "Expired
  tasks"; OQ-5 (c) #74; OQ-16 #116)*
- **AC-34** When the Moved mark detail is on, tasks the planner moved carry
  a small mark. Tapping it shows where the task came from and why, and
  offers Undo (`UndoMoves`). *(Views: "Week view" — Moved tasks; Tasks
  "Undo and move history")*

### Detail settings

- **AC-35** Each view has its own detail switches with exactly the defaults
  in the *Views* "Detail settings" table, and each view shows only the
  details that are on. The settings screen shows a live preview of the view
  while the user flips the switches. The switches, the start view, the
  hidden views and the calendar switch are kept on the server (AC-49), so
  they follow the user to a new phone. Where the *Views* table has a switch
  but does not say what the detail looks like (OQ-18 #121):
  - Week has no "Done count" switch: the owner left it out on 2026-12-22 to
    keep Week simple (it may come back after trial feedback). Today's done
    count stays as it is (the number of tasks done today).
  - Week "Busy time": each day row shows that day's busy blocks as time
    ranges only ("Optaget 8–15"), without titles.
  - Today "Busy time" in the list layout: each busy block is a row at its
    start time with its title, or "Optaget" if it has none; the row cannot
    be ticked or opened.
  - "Priority mark": a small mark on High tasks only, with the screen-reader
    label "Høj prioritet"; Normal and Low get no mark.
  - Next with "Time" off: only the clock time goes; "I dag" on a task that
    is open for the day stays.
  - "Icons" (owner, 2026-12-22; proposed defaults): Next, Today and Week
    each get a "Vis ikoner" switch, off by default. When it is on, each
    task shows its pictogram (AC-52) in front of its title. A task with
    no pictogram shows its type icon instead (the five icons of the add
    sheet, AC-36). In Next the picture is large (64 dp, above the title);
    in Today and Week it is 24 dp. The picture is decorative: screen
    readers skip it, so the title is not read twice. The switch is kept
    on the server with the other switches; settings saved before it
    existed read it as off.
  *(Views: "Detail settings", "Navigation"; decided question 7; OQ-7 (b)
  #76; OQ-18 #121; owner 2026-12-22 icons)*

### Tasks

- **AC-36** The plus button opens a sheet with the keyboard ready for the
  title, day chips Today (preselected), Tomorrow and Pick a day, and the
  five type icons in one row; picking a type fills in its defaults. "Add
  time" and "More" reveal the other fields of the *Tasks* "Task fields"
  table (except the two helper fields, see Out of scope). Title and day are
  enough to save, which sends `AddTask`. Titles the user used before are
  offered while typing. *(Views: "Task actions and adding a task" — Adding a
  task; Tasks "Task fields", "Task types")*
- **AC-52** Under "More", the add and edit sheet has a "Billede" row
  that opens a picker of Mulberry pictograms (ADR-0016). The picker can be
  searched by Danish words and browsed by category. Picking one sets the
  task's pictogram, and "Fjern billede" clears it. The pictogram belongs to
  the task (all its occurrences), is kept on the server, and is task
  content: it never appears in notifications, logs or emails, and helpers
  never get it for a private task. Settings has an "Om Stow" line that
  credits the pictograms ("Piktogrammer: Mulberry Symbols © Steve Lee,
  CC BY-SA 4.0"). *(Owner 2026-12-22: pictograms, Mulberry chosen by card
  instead of ARASAAC; design §8)*
- **AC-37** Tapping a task opens a sheet with Done and Postpone (as in
  Next), Edit, Anchor or Unanchor (`EditTask` with Anchored on, or
  `Unanchor`), Make private or Make shared (`EditTask`), History, and
  Delete at the bottom. Edit on a repeating task first asks "Only this
  time" or "This and all later times"; "This and all later times" sends
  `EditTask`, and "Only this time" opens the same fields for this time
  only and sends `EditOccurrence` (AC-48); a changed day or time also sends
  `MoveByHand`. *(Views: "Actions on a task"; Tasks "Task status and
  repetition" rule 5; OQ-4 (b) #73)*
- **AC-37a** In the task sheet every button has an icon beside its word.
  Done comes first, filled; Delete stands apart at the bottom in the error
  colour. Delete, Anchor, Unanchor, Make private and Make shared act at
  once, so each asks first in a dialog that names the task; the way back is
  in the same dialog and has the focus when it opens. Done does not ask,
  and Postpone, Edit and History open something of their own first. After
  a confirmed Delete the Undo of AC-39 still shows. *(Owner 2026-12-25;
  same rules as slice 005 AC-48)*
- **AC-38** History lists every move of the task with the old day, the new
  day, why (in plain words for each `MoveReasonDto`) and who made it, each
  with Undo (`UndoMoves`). Online it reads `GET /api/tasks/{id}/moves`;
  offline it shows the moves in the local copy. *(Views: "Actions on a
  task" — History; Tasks "Undo and move history"; slice 002 AC-21)*
- **AC-39** After Done, Skip or Delete, a small Undo button shows for 5
  seconds. Tapping it reverses the change, and the server never sees it:
  these actions wait 5 seconds in the queue before they can be sent, also
  across an app restart. *(Views: "Undo")*
- **AC-39a** A tick can be taken back. In Today, in Week and in a day
  opened from Week:
  - a task ticked on its card stays in its place with the tick shown for the
    5 seconds of AC-39; pressing the tick again takes it back, as Undo does,
    and the server never sees it. Only then does the task move to Done (in
    Week, leave the list);
  - a task in the folded Done group has its tick shown; pressing it sends
    `UnmarkDone`, and the task is at once back where it was before it was
    marked: the same day and time (in Tidligere if that time is over), or
    the waiting list. On an earlier day
    (AC-40) it is again among the tasks of that day that are not marked;
  - `UnmarkDone` works for as long back as a task can be marked late
    (default 7 days). It is rejected for a task that is not done;
  - the wait before Stow re-plans an undone task starts again when the tick
    is taken back, so the task does not jump on to another place at once;
  - statistics, the day's load and the helper's alerts then follow the task
    as any other task that is not done; ticked subtasks keep their ticks.

  *(Owner 2026-12-25, #243; Tasks "Task status and repetition" rule 4)*
- **AC-40** The user can go from Today to earlier and later days, one day at
  a time. The date at the top has an arrow on each side:
  - back, as far as a task can be marked late (default 7 days; with 0 days
    there is no arrow back from today);
  - forward, as far as Stow plans ahead (default 14 days);
  - at the last day in a direction that arrow is gone. On every day but today
    an "I dag" button stands at the top, in the same place each time, and
    leads straight back in one tap. The heading says which day it is, so it
    can't be mistaken for today. Pressing Today in the menu, or starting the
    app again, also shows today.

  A later day is as a day opened from Week (AC-30), with list and calendar. A
  day opened from Week keeps its way back to Week and has no arrows. On an
  earlier day:
  - the list shows the tasks that stand on that day: first those not marked
    ("Ikke markeret": Missed, Not moved, or still Planned), in time order,
    then Done, which is open here. Both show times and details as Today
    does. A task Stow moved to another day shows on its new day, and skipped
    tasks are left out as in Today. A day with nothing says so calmly;
  - a task that is not marked can be marked done (AC-39), skipped, or, when
    it is not Anchored, moved to today or a later day. A done task's tick can
    be taken back (AC-39a). A tap opens the task sheet;
  - there is no calendar, no day load, no "Push the rest of today" and no
    adding of a task to that day.

  Nothing in Today points to tasks from earlier days: Tidligere holds only
  today's own (AC-25a). A `TOO_LATE` rejection becomes a notice (AC-16). The
  helper's web app, User's view and "Se hvad hjælperen ser" have no arrows.
  *(Owner 2026-12-25; Tasks "Task status and repetition" rule 4; slice 002
  AC-15; replaces OQ-6 (a) #75)*

### Settings

- **AC-41a** The planning settings ask "Når en opgave ikke blev nået" ("When a
  task was missed"), with three choices:
  - **"Flyt den, når dagen er slut"** ("Move it when the day is over"), for
    all tasks: nothing is re-planned during the day because its time passed;
  - **"Flyt den, når dagen er slut, bortset fra opgaver, som skal færdiggøres
    samme dag"** ("..., except tasks that must be finished the same day"), the
    default: as the first, but a task whose Done by date is today gets a new
    time as in the third;
  - **"Flyt den samme dag"** ("Move it the same day"): Stow finds a new time
    once the wait has passed after the task should have been finished. It is
    later the same day if there is a free time, else on a later day.

  With the second and third choice the page also shows the wait: 30 minutes
  by default, down to 0.

  The choice is a plan setting on the server, and the settings page shows the
  same rule in one plain sentence. A helper who may change the user's settings
  can change it too (slice 005 AC-33). The wait counts from the task's time
  plus its duration everywhere it is used: re-planning, how long a task stays
  in Next (AC-22), and gentle repeats (slice 004 AC-4). With the first
  choice those two keep the 30 minutes. Users who already have settings get
  the default choice, and a wait of exactly 60 minutes (the old default)
  becomes 30. *(Owner 2026-12-25; 001 AC-11)*
- **AC-41** Settings hold: start view, hidden views, calendar on or off,
  the detail settings (AC-35); day limits and waking hours per weekday;
  busy time (add, change, remove, pause for a date range); grace period,
  look-ahead days, auto-move default, cancel near next repeat (days or
  off), ask after this many moves, late-marking days and the times of day;
  the account (AC-10) and Sign out (AC-9). Each plan-settings change sends
  one `UpdatePlanSettings`. The time zone is shown and follows the phone
  (AC-19). Busy time has a title and a Private switch (AC-50); a block
  without a title shows as "Optaget" (Busy). *(Views: "Navigation" —
  Settings; Tasks "Busy time", "Daily capacity and day load", "Automatic
  re-planning"; slice 002 AC-15; OQ-12 (b) #81)*

### Text, tone and accessibility

- **AC-42** All user-facing text lives in Compose resources, in Danish. Move
  reasons, reject reasons, load levels and list reasons are plain words, and
  counts read like "7 of 10", with no red marks, streaks or blame. A test
  fails if a screen holds a hard-coded user-facing string. *(CLAUDE.md
  "Architecture rules"; design §2 "Trial support"; Tasks "Completion
  statistics" — Tone, "Moved many times" — without blame)*
- **AC-43** Text follows the phone's font size setting, and every control
  that has only an icon (tick, anchor, plus, settings, moved mark) has a
  Danish label for the screen reader. *(No product spec section asks for
  this; ADR-0003 "Consequences" (checked on real phones); OQ-11 (a) #80)*

### Privacy

- **AC-44** The local plan and the session token are not in cloud or
  device-transfer backups: Android has backups turned off for the app's
  data, the iOS database file is excluded from backup and the Keychain item
  is this-device-only. *Manual* check on both phones, plus a test of the
  Android manifest and the iOS store set-up where they can run. *(design
  §8.5)*
- **AC-45** The phone sends task data only to the configured Stow server,
  over HTTPS (release builds allow no plain HTTP). The apps contain no
  analytics, crash-reporting or advertising SDKs, and `shared/client`,
  `shared/ui` and the app shells log no task text, notes, emails or tokens;
  the Ktor client logs no bodies or headers. A test scans the main sources
  and the dependency list for these. *(design §8.1, §8.5, §8.6, §8.7)*

### Check on real phones

- **AC-46** *Manual:* the owner runs one written walk-through on a real
  iPhone and a real Android phone: sign in, set up, add a task of each
  type, mark done and undo, postpone, push the rest of today and undo, drag
  in Week, go offline, make changes, come back online and see them synced,
  sign out. A Maestro flow for the same steps is written, to be run by hand
  or in a later CI job. *(design §10 phase 4; ADR-0013 "Consequences";
  architecture "Tests")*

### Server and API additions (owner answers 2026-12-12)

- **AC-47** `PostponeToAnotherDay(taskId, repeatDate)` re-plans one
  occurrence with the push rules (*Tasks* "Push the rest of the day"),
  searching from tomorrow: it lands on the first day with room, or on the
  waiting list. Its move is stored with reason `POSTPONED` ("Udsat" in
  plain words) and actor USER, and Undo (`UndoMoves`) brings it back. An
  Anchored occurrence is refused with `ANCHORED`; any occurrence that is
  not Planned (Done, Skipped, Expired, Waiting, Missed) with
  `NOT_APPLICABLE`. An occurrence already on a later day searches from the
  day after its own day, never earlier. For a task that repeats every day,
  the server applies the action as a skip of that occurrence (status
  Skipped, no move), since tomorrow's repeat covers it (OQ-15 (b) #96).
  The planner function is pure and
  deterministic like the rest of `shared/planner`. *(Views: "Next task
  view" — Postpone, "Another day"; OQ-2 (a) #71; CLAUDE.md "Anchored tasks
  never move")*
- **AC-48** `EditOccurrence(taskId, repeatDate, title?, energy?,
  durationMinutes?, note?)` stores changes for that one time of a
  repeating task. The occurrence shows the changed values in every view and
  in the change feed; the series and its other times keep theirs, and a
  later `EditTask` on the series leaves the changed fields of this time as
  they are. Planning uses the changed energy and duration for that day.
  Completion statistics still count the occurrence in its series. An empty
  field means "same as the series". Fields follow the same limits as
  `AddTask`. *(Tasks "Task status and repetition" rule 5; OQ-4 (b) #73)*
- **AC-49** View settings (start view, hidden views, calendar on or off,
  and each view's detail switches with the *Views* defaults) are stored per
  account on the server, changed by `UpdateViewSettings` and sent in the
  change feed. A new account starts with the defaults. They hold no task
  content. Helpers change them only from phase 6, through the permission
  model. *(Views: "Detail settings"; OQ-7 (b) #76)*
- **AC-50** Busy time has a title (at most 60 characters, optional) and a
  Private switch, stored by the server in `BusyBlockDto` and changed with
  `UpdatePlanSettings`. The app shows the title on the calendar and in
  settings. A private busy block's title is never sent to a helper: the
  helper serializer drops it and helpers see only that the time is busy
  (design §8 rule 2; enforced from phase 6, with a server test now that the
  helper serializer drops it). Busy titles are task text for the logging
  rules (design §8 rule 6). *(Tasks "Busy time"; OQ-12 (b) #81)*
- **AC-51** The server serves `/.well-known/apple-app-site-association`
  and `/.well-known/assetlinks.json` from configuration (Apple Team ID and
  bundle id; Android package name and signing-certificate SHA-256
  fingerprint), and a `/sign-in` page (AC-7) that shows no account data and
  sends no token to third parties. Nothing about these comes from the
  repository: the values are server settings, and without them the files
  answer 404 and paste-in still works (AC-6). *(ADR-0009; OQ-1 (a) #70)*

## What this slice leaves ready for later phases

- **Phase 5 (reminders, follow-up):** the plan listener (AC-20) for the
  `ReminderScheduler`; the occurrence's `postponedTo` is already synced and
  shown; settings has room for a Reminders and a Follow-up section; the
  sync engine has one `syncNow()` entry point that a push nudge or a
  background fetch can call. Signals (`SignalDto`: entered waiting list,
  keeps sliding, expired) are not in the change feed yet; phase 5 adds them
  to the feed for the morning note and the "keeps sliding" question.
- **Phase 6 (helpers):** the view logic and screens in `shared/ui` take a
  plan and settings as input, so the helper's "User's view" can reuse them
  in Wasm with an in-memory store (ADR-0004, ADR-0007); detail settings sit
  on the server (AC-49), ready for a helper with Full support to change
  them; the two helper fields are kept on
  every task the app edits; the `/sign-in` path is shared with the helper
  web app's sign-in (AC-51).
- **Phase 7 (trial polish):** a slot in settings for the feedback button
  and a first-start hook before setup for the consent screen; no usage log
  is written in this slice.

## Open questions

The owner answered OQ-1 to OQ-12 on 2026-12-12 (one decision each, recorded
on the issues). OQ-13 is an environment setting, not a spec question.

- **OQ-1 How does the emailed sign-in link reach the app?** ADR-0009 does
  not say. Options: (a) iOS universal links and Android App Links on the
  server's domain, a small `/sign-in` fallback page on the server, and
  pasting the link into the app as a backup; (b) pasting the link or token
  only, no server change; (c) a custom URL scheme (`stow://`) through a
  redirect page. **Recommended: (a).** Universal links need the Apple Team
  ID (design §11, Apple Developer account) and the domain; App Links need
  the APK signing certificate's fingerprint. Both come from server
  configuration, not the repository. (c) lets another app claim the scheme
  and catch the token. Until (a) is set up, (b) works on its own.
  **Answered 2026-12-12: (a)** (#70).
- **OQ-2 What does Postpone → "Another day" send?** The API has no action
  for "re-plan this one task now". Options: (a) a new action that runs the
  push rules for this one occurrence, starting tomorrow (planner, server
  and `shared/api` change, a reason "postponed" in the move history); (b)
  `MoveByHand` to tomorrow (no server change, but it is logged as by hand,
  stops the task from being moved aside, and ignores capacity); (c) the
  user picks the day (`MoveByHand`). **Recommended: (a)**, because the
  *Views* spec says Stow re-plans it.
  **Answered 2026-12-12: (a)** (#71).
- **OQ-3 What do "Later today" and "pick a time" do when the server cannot
  apply them?** `PostponeReminder` only applies to fixed-time tasks, and
  `MoveByHand` refuses Anchored tasks. Options: (a) for a task open for the
  day, Later today only keeps it out of Next until the chosen time, on the
  phone; Anchored tasks get 15/30/60 minutes but no "pick a time"; (b) hide
  Later today for tasks open for the day; (c) let the server store a
  postponed time for tasks open for the day too. **Recommended: (a).**
  **Answered 2026-12-12: (a)** (#72).
- **OQ-4 What can "Only this time" change on a repeating task?** `EditTask`
  changes the whole series; there is no per-occurrence edit. Options: (a)
  only this time's day and time (`MoveByHand`); other fields say they apply
  to all later times; (b) a new server action that keeps per-occurrence
  changes (title, energy, duration, note); (c) skip this time and add a
  one-off copy (breaks the statistics for the series). **Recommended: (a)**
  for the trial, (b) later if testers ask.
  **Answered 2026-12-12: (b)** (#73).
- **OQ-5 How does "Let it go" work on the expired list?** `MarkSkipped`
  works on Expired occurrences only within the late-marking limit, and not
  at all on Cancelled ones; `DeleteTask` would delete the whole series.
  Options: (a) a new action that takes an occurrence off the list and keeps
  its status for history and statistics; (b) `MarkSkipped` where it works,
  and the rest cannot be let go; (c) the list shows only the last 30 days.
  **Recommended: (a).**
  **Answered 2026-12-12: (c)** (#74).
- **OQ-6 Where does late marking happen?** The *Tasks* spec allows marking
  up to 7 days back; the *Views* spec shows no past days. Options: (a) a
  folded "Earlier, not marked (n)" group at the bottom of Today, hidden
  when empty; (b) only from the task sheet's history; (c) Week scrolls back
  7 days. **Recommended: (a).**
  **Answered 2026-12-12: (a)** (#75).
  **Changed by the owner 2026-12-25:** tasks from earlier days are reached by
  going back day by day in Today (AC-40); the group holds only today's own
  (AC-25a).
- **OQ-7 Where are view settings kept?** The start view, hidden views,
  calendar switch and detail switches are not in `PlanSettingsDto`, but the
  *Views* spec says a helper with Full support can change detail settings.
  Options: (a) on the phone only in this slice, moved to the server in
  phase 6; (b) on the server now (a new settings type and action).
  **Recommended: (a).**
  **Answered 2026-12-12: (b)** (#76).
- **OQ-8 Does the phone re-plan on its own while offline?** ADR-0006 allows
  the phone to run the planner "to keep the plan sensible while offline".
  Options: (a) no: show the last synced plan and the user's own changes
  until the server's re-plan arrives; (b) run `Planner.replan` on the local
  copy when the app opens offline, replaced by the server's result on sync.
  **Recommended: (a)**, because local moves that the server later undoes
  would make tasks jump; revisit after the trial.
  **Answered 2026-12-12: (a)** (#77).
- **OQ-9 What does the app show while offline or with unsent changes?** The
  *Views* spec does not say. Options: (a) one quiet line only when changes
  have waited over 1 minute or the last sync is over 15 minutes old; (b) a
  small sync icon always; (c) a mark on each unsent row.
  **Recommended: (a).**
  **Answered 2026-12-12: (a)** (#78).
- **OQ-10 Accept ADR-0014 (test-only JVM targets, Android build switch)?**
  Options: (a) accept: `shared/client` and `shared/ui` get a JVM target for
  tests only (Compose screen tests run headless on the JVM), and Android
  targets are built only where an Android SDK is present; (b) Android
  always on and no JVM target for `shared/ui`: screen tests run as Android
  instrumented tests in CI only, and agents cannot build at all in the
  sandbox; (c) as (a) but screen tests only in Android CI.
  **Answered 2026-12-12: (a), ADR-0014 accepted** (#79).
- **OQ-11 Accessibility basics in the trial build?** The *Views* spec does
  not mention them. Options: (a) follow the phone's font size and label
  icon-only controls for screen readers (AC-43); (b) leave it for later.
  **Recommended: (a)**, it is cheap with Compose.
  **Answered 2026-12-12: (a)** (#80).
- **OQ-12 Busy time has no title in the API.** The *Tasks* spec gives busy
  time a title and Private, but `BusyBlockDto` has neither. Options: (a)
  show busy time with a neutral label ("Busy") in this slice and add the
  fields in a later `spec-change`; (b) add title and Private to
  `BusyBlockDto` and the server now. **Recommended: (a).**
  **Answered 2026-12-12: (b)** (#81).
- **OQ-13 May agent sessions reach Google's Maven repository?** Compose
  Multiplatform, the AndroidX libraries and the Android Gradle Plugin come
  from `maven.google.com`/`dl.google.com`, which the agent sandbox blocks,
  so `shared/ui` and the Android parts can only be built and tested in CI.
  Options: (a) allow those hosts in the agent environment's network
  settings; (b) keep them blocked and rely on CI for every screen task.
  **Recommended: (a)**; the plan works with (b), but each screen fix then
  needs a CI round.
  **Answered 2026-12-12: (a)** — the owner allowed the hosts.
- **OQ-14 Sending edge cases** (#91): a single action still too large or any
  other 4xx is kept and retried with backoff, never dropped; actions without
  a result stay queued; rejected actions without a task get a notice of
  their action kind; a rejected edit is named by the stored title.
  **Answered 2026-12-15: the suggested defaults** (implemented in T-8).
- **OQ-15 "Another day" for a task that repeats every day** (#96): tomorrow
  already has its own repeat, so the push rules would cancel it. Options:
  (a) keep the push rules; (b) skip today, since tomorrow's repeat covers
  it; (c) move it anyway. **Recommended: (b).**
  **Answered 2026-12-15: (b)** — AC-24 and AC-47 updated, task T-31a.
- **OQ-16 Can a cancelled repeat be re-planned from the expired list?**
  (#116) `ReplanExpired` only accepts Expired occurrences. Options: (a) no,
  only Expired entries get "Planlæg igen", and cancelled repeats are shown
  for information; (b) yes, with a server change. **Recommended: (a).**
  **Answered 2026-12-16: (a)** — AC-33 updated; T-24 already built it.
- **OQ-17 Energy and rest after school or work in first-time setup.** The
  *Tasks* spec gives busy time an energy cost and rest after, but AC-11
  asked only days and hours. Options: (a) use the spec's examples (4
  points, 60 minutes) without asking; (b) ask both in one more setup step
  (1 to 6 points; none, 30, 60 or 90 minutes); (c) count nothing until set.
  **Recommended: (a).** **Answered 2026-12-16: (b)** — AC-11 updated, task
  T-19a.
- **OQ-18 What some detail switches show** (#121): Week done count, Week
  busy time, Today list busy time, the priority mark, and Next with Time
  off. **Owner decided 2026-12-22:** no Done count switch in Week. **Proposed
  defaults (2026-12-22, owner to confirm in the spec-change PR):** busy
  time ranges without
  titles in Week; busy rows with titles in the Today list; a mark on High
  only; Time off hides only the clock time. Written into AC-35; task T-27a.
