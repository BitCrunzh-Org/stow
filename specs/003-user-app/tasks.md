# 003 — Tasks

Each task is one PR (aim for under ~400 changed lines). Test-writer first,
then implementer. **Runs in** says where the task's tests can run: *sandbox*
(the agent's Linux machine), *CI* (GitHub Linux runner with the Android SDK
and Google's Maven repository), *macOS* (a Mac or the macOS CI job). A task
that runs only in CI or on macOS is done when that check is green.

All open questions were answered on 2026-12-12. A task marked **needs
T-n** waits for that task to merge. The server tasks T-30, T-31 and T-35
to T-37 may be done before the screens that use them.

### Foundations

- [x] **T-1 Build set-up** — modules `:shared:client`, `:shared:ui`,
      `:apps:android`; version catalog entries (AGP, Compose Multiplatform
      and compiler plugin, Navigation Compose, Lifecycle ViewModel, Koin,
      Ktor client, SQLDelight, kotlinx-coroutines, activity-compose); the
      ADR-0014 JVM test target and Android switch in the convention
      plugins; empty modules that compile; dependency-direction test;
      `docs/architecture.md` layout line updated.
      *(AC-1, AC-4)* — runs in: sandbox (non-Android), CI
- [x] **T-2 API types for the client** — move the request and response
      types from `app.stow.server.routes` to `shared/api` (`Requests.kt`,
      `Responses.kt`), add `Routes.kt`; server imports them; JSON round
      trips; no behaviour change. *(supports AC-5, AC-6, AC-10, AC-14,
      AC-15, AC-28, AC-38)* — runs in: sandbox, CI
- [x] **T-3 Local store** — SQLDelight schema (server copy, sync state,
      pending actions, notices, view prefs, local snooze), `LocalStore`,
      `applyFeed` in one transaction, `wipe`, driver factory with the JVM
      in-memory driver for tests. *(AC-12)* — runs in: sandbox (JVM), CI
- [x] **T-4 API client** — `StowApi` over the Ktor client with typed
      results per route, bearer token from a `TokenStore` interface (JVM
      in-memory fake), no logging plugin; MockEngine tests per status code.
      *(AC-8 part, AC-14 part, AC-45 part)* — runs in: sandbox, CI
- [ ] **T-5 Secure token store** — *iOS half postponed (ADR-0017); Android half now* — `actual` token stores: iOS Keychain
      (this device only, after first unlock), Android Keystore AES-GCM with
      ciphertext in app-private preferences. *(AC-8, AC-44 part)* — runs in:
      CI (Android), macOS (iOS)

### Sync engine

- [x] **T-6 Action queue** — `ActionQueue`: unique ids (`Uuid.random()`),
      order, persistence across restarts, the 5-second hold for Done, Skip
      and Delete, cancel for Undo. *(AC-13, AC-39 logic)* — runs in:
      sandbox, CI
- [x] **T-7 Local apply** — `LocalApply`: server copy + unsent actions →
      the shown plan, for every action type (push through
      `Planner.pushRestOfDay`); no automatic re-plan on the phone.
      *(AC-13, AC-16 part, AC-18)* — runs in: sandbox, CI
- [x] **T-8 Sync: sending** — send due actions in order in batches of at
      most 500, split on 413, stop on 401, resend the same ids after errors
      with backoff up to 5 minutes; results; rejections → notices.
      *(AC-14, AC-16)* — runs in: sandbox, CI
- [x] **T-9 Sync: pulling** — pull with cursor, snapshot without one,
      `invalid_cursor` → full replace; triggers (start, foreground, after
      send, network back, 5-minute timer); `SyncStatus` for the quiet line;
      plan listeners. *(AC-15, AC-16, AC-17 logic, AC-20)* — runs in:
      sandbox, CI
- [x] **T-10 Session, first start and time zone** — `SessionManager` (link
      request, redeem with the nickname loop, 401, same or other account,
      sign out, nickname), `SignInLink` parsing, `FirstStart` (first plan
      settings with the phone zone, no action before it), `TimeZoneWatch`.
      *(AC-5, AC-6, AC-7 parsing, AC-9, AC-10, AC-11 logic, AC-19)* — runs
      in: sandbox, CI

### View logic (pure, in `shared/client`)

- [x] **T-11 Next, Postpone choices and view prefs** — which task is next,
      "Then:", done count, "Nothing more today"; postpone choices per task
      kind and the action each sends (Another day → `PostponeToAnotherDay`,
      not for Anchored); local snooze for tasks open for the day; detail
      switches with the *Views* table defaults, start view, hidden views,
      read from the synced view settings. **Needs T-31, T-36.** *(AC-21,
      AC-22, AC-23, AC-24, AC-35 logic)* — runs in: sandbox, CI
- [x] **T-12 Today logic** — list groups, calendar items (busy blocks with
      rest, fixed tasks, open strip), day load through `Planner.dayLoad`,
      push button visibility, "Earlier, not marked" candidates. *(AC-25,
      AC-26, AC-27, AC-28 visibility, AC-40)* — runs in: sandbox, CI
- [x] **T-13 Week, lists and moves logic** — day rows with counts, load and
      birthdays; hand-move rules with the Anchored ask; waiting list;
      expired list of the last 30 days with reasons and filters; moved
      marks and history rows.
      *(AC-30 … AC-34, AC-38)* — runs in: sandbox, CI
- [x] **T-14 Task form logic** — add/edit form state from type defaults,
      validation, recent titles, "Only this time" (`EditOccurrence`, plus
      `MoveByHand` for a new day or time) vs series, anchor and private
      toggles to actions. **Needs T-35.** *(AC-36, AC-37, AC-48 client)* —
      runs in: sandbox, CI
- [x] **T-15 Push flow** — preview from the server after flushing the
      queue, local fallback offline or after 3 seconds, preview text parts,
      confirm, same-day undo (cancel pending or `UndoMoves`). *(AC-28,
      AC-29)* — runs in: sandbox, CI

### Screens and app shells

- [x] **T-16 UI foundation** — theme (sizes in `sp`), Danish string
      resources and plain words for reasons and load levels, Koin modules,
      navigation shell (bottom bar, start view, hidden views, settings
      button, plus button), quiet sync line, notices. *(AC-16 UI, AC-17,
      AC-21, AC-42 part, AC-43 part)* — runs in: CI
- [x] **T-17 Android shell** — `apps/android` activity and application,
      manifest (backups off, no cleartext in release, App Links filter for
      `/sign-in`), base URL in `BuildConfig`, `check` depends on
      `assembleDebug`; manifest test. *(AC-2, AC-7 Android, AC-44 Android,
      AC-45 part)* — runs in: CI; *manual* on a real Android phone
- [ ] **T-18 iOS shell** — *postponed (ADR-0017)* — — `apps/ios` Xcode project around
      `MainViewController()`, framework build phase, Associated Domains,
      `onOpenURL`, base URL in `Info.plist`, database file excluded from
      backup. *(AC-3, AC-7 iOS, AC-44 iOS)* — runs in: macOS; *manual* on a
      real iPhone
- [x] **T-19 Sign-in and setup screens** — email, check mail, paste link,
      nickname; day limits and school-or-work setup. *(AC-5, AC-6, AC-7,
      AC-11)* — runs in: CI
- [x] **T-20 Next view** — task, Done, Postpone sheet, Undo bar, nothing
      left. *(AC-22, AC-23, AC-24, AC-39)* — runs in: CI
- [x] **T-21 Today list and push** — list groups, tick, swipe to Postpone,
      push screen with preview, confirm, Undo. *(AC-25, AC-28, AC-29)* —
      runs in: CI
- [x] **T-21b Push Undo survives a restart** — the push's Undo stays
      available until midnight even if the app is closed and opened again
      (today it is kept in memory only). *(AC-29; #26 answer 6)* — runs in:
      sandbox
- [x] **T-22 Today calendar and load** — list/calendar switch, timeline,
      busy blocks, open strip, tap empty slot to add, load bar. *(AC-26,
      AC-27)* — runs in: CI
- [x] **T-23 Week view and waiting list** — rows, tap a day, drag and drop
      with the Anchored ask, waiting line and list. *(AC-30, AC-31, AC-32)*
      — runs in: CI
- [x] **T-24 Expired list, moved mark and history** — expired line, list
      and filters, re-plan, moved mark, history with Undo.
      *(AC-33, AC-34, AC-38)* — runs in: CI
- [x] **T-25 Add and edit task sheet** — title with keyboard, day chips,
      type icons, Add time, More (all fields but the two helper fields),
      recent titles, edit with "Only this time" / "This and all later
      times". *(AC-36, AC-37 edit)* — runs in: CI
- [x] **T-26 Task sheet and late marking** — Done, Postpone, Anchor or
      Unanchor, Make private or shared, History, Delete, Undo; "Earlier, not
      marked" group. *(AC-37, AC-39, AC-40)* — runs in: CI
- [x] **T-27 View settings** — start view, hidden views, calendar switch,
      detail switches per view with a live preview, saved with
      `UpdateViewSettings`. *(AC-21, AC-35, AC-49 UI)* — runs in: CI
- [x] **T-28 Plan settings and account** — day limits, waking hours, busy
      time with title, Private and pauses, planner settings, time zone
      shown, nickname, sign out. **Needs T-37.** *(AC-9, AC-10, AC-41,
      AC-50 UI)* — runs in: CI
- [x] **T-29 Privacy, text and accessibility checks** — scan tests: no
      hard-coded user-facing strings in screens, no logging of task text or
      tokens, no analytics or crash SDKs in the dependency list; every
      icon-only control has a label; font scaling test. *(AC-4, AC-42,
      AC-43, AC-45)* — runs in: sandbox (client), CI (ui, apps)

### Server, API and planner additions (owner answers 2026-12-12)

- [x] **T-30 Sign-in link files** — `/.well-known/apple-app-site-association`
      and `/.well-known/assetlinks.json` from optional environment
      variables, `/sign-in` fallback page that never echoes the token,
      `.env.example` and self-hosting notes. *(AC-7, AC-51)* —
      runs in: sandbox (with a DB), CI
- [x] **T-31 Postpone to another day** — `PostponeToAnotherDay` in
      `shared/api`, `MoveReasonDto.POSTPONED`, `Planner.postponeToAnotherDay`
      (one occurrence by the push rules from tomorrow, waiting list when
      there is no room, Anchored refused), server action with the Anchored
      and status guards, move with actor USER and Undo. *(AC-24, AC-47)* —
      runs in: sandbox (with a DB), CI
- [x] **T-31a Another day for daily tasks** — a `PostponeToAnotherDay` for
      a task that repeats every day is applied as a skip of that occurrence
      on the server and in `LocalApply`; Waiting and Missed are refused;
      later-day search starts the day after the occurrence's own day.
      The sheet's "Skip today" wording is in T-11. *(AC-24, AC-47;
      OQ-15 (b) #96)* — runs in: sandbox (with a DB), CI
- [ ] ~~**T-32 Let an expired task go**~~ — dropped: the owner chose to show
      only the last 30 days and no "Let it go" (OQ-5 c, AC-33).

### Owner-only and manual

- [ ] **T-33 CI workflows (owner-only, `.github/`)** — in `ci.yml`: raise
      the `build` job timeout if the Android build needs it and cache the
      Android build; add a macOS job (pull requests to `main` only,
      ADR-0002) that runs `./gradlew iosSimulatorArm64Test` and builds
      `apps/ios` with `xcodebuild` for the simulator; neither job uploads
      an installable build anywhere testers can reach (trial gate). An agent
      may draft the change in a PR labelled `spec-change`; only the owner
      merges it. *(AC-1, AC-3)*
- [ ] **T-34 Phone walk-through and Maestro flow** — the written AC-46
      walk-through in `specs/003-user-app/walkthrough.md`, a Maestro flow
      for it in `e2e/maestro/` (layout updated in `docs/architecture.md`);
      the owner runs it on both phones. Not a tester build: the trial gate
      still holds. *(AC-46)* — *manual*

### Added after the owner's answers (2026-12-12)

- [x] **T-35 Per-occurrence edits** — `EditOccurrence` in `shared/api`,
      `OccurrenceOverridesDto` on `OccurrenceDto` (default null),
      migration `V4__occurrence_overrides.sql`, server action with limits as
      `AddTask`, overrides in the change feed, a series `EditTask` keeps the
      overridden fields of that time; the planner uses an override's energy
      and duration for that day. *(AC-48)* — runs in: sandbox (with a DB),
      CI
- [x] **T-36 View settings on the server** — `ViewSettingsDto` with the
      *Views* defaults, `UpdateViewSettings`, table `view_settings`
      (migration `V5__view_settings.sql`), change feed entry, defaults for a
      new account. *(AC-49)* — runs in: sandbox (with a DB), CI
- [x] **T-37 Busy time title and Private** — `BusyBlockDto.title` (≤ 60,
      optional) and `private` with defaults, validation in `ActionBatch`,
      stored in the existing busy-blocks JSON; pure `forHelper(busyBlock)`
      in `shared/domain` that drops a private block's title, with a test;
      no busy title in logs. *(AC-50)* — runs in: sandbox (with a DB), CI

### Added after the owner's answers (2026-12-16)

- [x] **T-19a Ask energy and rest for school or work in setup** — when the
      user gives school-or-work days and hours, setup shows one more step:
      how tiring it is (1 to 6 points, prefilled 4) and rest after (none,
      30, 60 or 90 minutes, prefilled 60); the busy blocks it sends use the
      answers. Skipping school or work skips this step. *(AC-11, OQ-17)* —
      runs in: CI

### Added after OQ-18 (2026-12-22)

- [x] **T-27a Detail switches that showed nothing** — Week "Busy time"
      (time ranges, no titles) and Today list "Busy time" (busy rows with
      title or "Optaget", not tappable), each shown only while its switch is
      on and in the live preview; remove the Week "Done count" switch from
      the view settings and preview (the server field stays, ignored).
      *(AC-35, OQ-18)* — runs in: CI

### Added after the owner's screenshot feedback (2026-12-22)

- [x] **T-27b Today groups and Week day headings** — Today list: one "Med
      tidspunkt" group for every task with a time (the Now group and At set
      times merge), "Earlier, not marked" moves to the top, folded groups
      show an arrow and open or close on a tap; Week: days clearly separated
      and day headings clearly different from task titles. *(AC-25, AC-30,
      AC-40)* — runs in: CI
- [x] **T-27d Today group names** — the owner's names: "Tidligere (n)"
      for Earlier, not marked and "Nu og senere" for the group with a
      time (Compose resources; Earlier stays closed when Today opens).
      *(AC-25, AC-40)* — runs in: CI
- [x] **T-27c Icons in the views** — a "Vis ikoner" switch for Next,
      Today and Week (off by default, last field of each view's details
      in `shared/api`, old settings read as off); when on, the task's
      pictogram, or its type icon if it has none, shows with its title in
      each view and in the settings preview, hidden from screen readers.
      Needs T-38. *(AC-35)* — runs in: CI
- [x] **T-38 Pictogram field** — optional `pictogram` on the task (last
      field of the task DTO and actions, server column in a new Flyway
      migration, format `[a-z0-9_]{1,64}` checked on the server, client
      store and sync). Not in notifications or logs. *(AC-52)* — runs in:
      sandbox
- [x] **T-39 Pictogram set and picker** — about 150 hand-picked Mulberry
      symbols as vector drawables with a catalogue (name, category, Danish
      words), the "Billede" picker in the add and edit sheet, the "Om
      Stow" credit line and a `NOTICE` file. Needs ADR-0016 accepted.
      *(AC-52)* — runs in: sandbox
- [x] **T-40 Clearer buttons in the task sheet** — icons, and a question
      before Delete, Anchor, Unanchor, Make private and Make shared. Uses
      the parts from slice 005 T-30. *(AC-37a)* — runs in: sandbox, CI
- [x] **T-41 Task cards in Today and Week** — a card per task with a tick
      and a Move button, the tick alone on an Anchored one. *(AC-29a)* —
      runs in: sandbox, CI
- [x] **T-42 Take a mark as done back** — the `UnmarkDone` action in
      `shared/api`, the server and the phone's local copy, with the place the
      task had, and the helper's right to mark (slice 005 AC-49) and
      Activity line. *(AC-39a)* — runs in: sandbox (with a DB), CI
- [x] **T-43 Taking a tick back on the cards** — the ticked card stays 5
      seconds, and the tick in Done can be pressed. Also in the helper's
      Plan (slice 005 AC-49). Needs T-41 and T-42. *(AC-39a)* — runs in:
      sandbox, CI
- [ ] **T-44 Going to other days from Today** — arrows back and forward and
      an "I dag" button in Today, the list of an earlier day with its tasks
      not marked and done, and "Tidligere" with today's own passed tasks
      only. *(AC-40, AC-25a, with AC-25, AC-29a, AC-39a)* —
      runs in: sandbox, CI
- [ ] **T-45 When missed tasks are re-planned** — the setting in
      `shared/domain`, `shared/api` and the server (with a migration), the
      planner's end of day or same day, the wait from the task's end, and the
      server's jobs. *(001 AC-6, AC-11; 002 AC-22; AC-41a without its page)* —
      runs in: sandbox (with a DB), CI
- [ ] **T-46 The setting for missed tasks** — the two choices and the wait on
      the planning page, for the user and for a helper who may change it.
      Needs T-45. *(AC-41a)* — runs in: sandbox, CI
