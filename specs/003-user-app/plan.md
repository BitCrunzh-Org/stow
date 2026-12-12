# 003 — Plan

## Modules

```
shared/client  app.stow.client   common (jvm for tests, android, ios, wasmJs); depends on domain, planner, api
shared/ui      app.stow.ui       common (jvm for tests, android, ios, wasmJs); depends on client
apps/android   app.stow.android  Android application (AGP); depends on ui
apps/ios       Xcode project     wraps the `StowShared` framework built from shared/ui
shared/api     app.stow.api      gains the request/response types the client needs
server         app.stow.server   uses those types; sign-in link files (OQ-1); new actions (OQ-2, OQ-5)
```

Targets follow ADR-0014 (Proposed, OQ-10): a JVM target for tests only, and
Android targets only where an Android SDK is present. `wasmJs` stays
compiling so phase 6 can reuse the logic and screens, but this slice ships
no Wasm store or screen.

### Libraries

All are in the architecture table or are parts of a library in it:

| Use | Library (artifacts) |
| --- | --- |
| UI | Compose Multiplatform (runtime, foundation, material3, resources, ui-test), Compose compiler plugin |
| Navigation, view models | JetBrains Navigation Compose, Lifecycle ViewModel Compose |
| DI | Koin (core, compose) |
| HTTP | Ktor client (core, content-negotiation, kotlinx-json, auth; engines: Darwin on iOS, OkHttp or Android on Android; MockEngine in tests) |
| Store | SQLDelight (runtime, coroutines extensions; drivers: android, native, sqlite JVM for tests) |
| Coroutines | kotlinx.coroutines (core, android, test) |
| Android | Android Gradle Plugin; `androidx.activity:activity-compose` as the small Apache-2.0 helper that hosts Compose in the Android activity |

No secure-storage or settings library: the token store is `expect`/`actual`
on the platform APIs (Keychain via `platform.Security`, Android Keystore via
`java.security.KeyStore` and `javax.crypto`), and app preferences are a
table in the SQLDelight store. No Turbine or other test helpers outside the
table; flows are tested with kotlinx-coroutines-test. So no new ADR is
needed for libraries.

## `shared/api` additions (T-2)

The client must parse what the server sends, so these move from
`app.stow.server.routes` to `app.stow.api` unchanged in JSON shape, and the
server imports them:

| File | Types |
| --- | --- |
| `Requests.kt` | `LinkRequest(email)`, `SessionRequest(token, nickname?)`, `NicknameRequest(nickname)`, `ActionsRequest(actions)` |
| `Responses.kt` | `ActionsResponse(results)`, `SessionResponse(token, account)`, `PushPreviewResponse(moves, occurrences, staying)`, `MovesResponse(moves)`, `ResultResponse(result)` (the fixed error bodies, with the known values as constants: `invalid_cursor`, `nickname_required`, `invalid_nickname`, `invalid_token`, …), `AuthLinkResponse(result)` |
| `Routes.kt` | path constants: `/auth/link`, `/auth/session`, `/auth/sign-out`, `/api/me`, `/api/actions`, `/api/changes`, `/api/push-preview`, `/api/tasks/{id}/moves`, `/sign-in` (slice 002 plan named this file; it was not built) |

Server tests that import the moved types get their imports changed (a
compile fix the test-writer agrees to); no server behaviour changes.

## `shared/client` (AC-4 … AC-20, AC-22 … AC-40 logic)

Package `app.stow.client`. Everything here is common Kotlin unless marked.
"Now" comes from an injected `kotlin.time.Clock` and the plan's
`TimeZone`, so tests control time; the planner still gets `Now` passed in.

| Package / file | Contents | ACs |
| --- | --- | --- |
| `store/Stow.sq` (SQLDelight) | tables `task`, `occurrence`, `move`, `plan_settings` (server copy, JSON columns for the DTOs), `sync_state` (cursor, last pull time, account email), `pending_action` (local seq, `client_action_id`, action JSON, `not_before`, attempts), `notice` (reject reason, task id, title copy), `view_prefs` (start view, hidden views, calendar on, detail switches), `local_snooze` (OQ-3) | AC-12, AC-13, AC-35 |
| `store/LocalStore.kt` | interface over the queries; `SqlDelightStore`; `applyFeed(feed)` in one transaction; `wipe()` | AC-12, AC-15, AC-9 |
| `store/DriverFactory.kt` | `expect` driver factory; `actual`s: Android, native (iOS), JVM in-memory (tests). iOS marks the database file excluded from backup | AC-12, AC-44 |
| `net/StowApi.kt` | Ktor client wrapper, one suspend function per route, typed results (`Ok`, `Rejected(code)`, `Unauthorized`, `TooLarge`, `NetworkError`, `ServerError`); bearer token from `TokenStore`; `StowJson`; no Logging plugin; base URL from the app shell | AC-5, AC-6, AC-10, AC-14, AC-15, AC-28, AC-38, AC-45 |
| `auth/TokenStore.kt` | `expect class SecureTokenStore`; `actual` iOS Keychain (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`), Android Keystore AES-GCM key + ciphertext in app-private preferences, JVM in-memory for tests | AC-8, AC-44 |
| `auth/Session.kt` | `SessionManager`: request link, redeem token (nickname loop), 401 handling, same/other account check, sign out, nickname change | AC-5, AC-6, AC-9, AC-10 |
| `auth/SignInLink.kt` | parses a pasted or opened link (`<base>/sign-in?token=…`) or a bare token | AC-6, AC-7 |
| `sync/ActionQueue.kt` | `enqueue(action)` with `Uuid.random()` ids; `not_before = now + 5 s` for Done, Skip and Delete; `cancel(clientActionId)` for Undo | AC-13, AC-39 |
| `sync/LocalApply.kt` | pure: server copy + unsent actions → the plan the views show. Add (occurrences from `RepeatRule` for the window), edit, delete, done, skip, postpone, hand move, unanchor, push (`Planner.pushRestOfDay`), undo, re-plan expired (to waiting), settings | AC-13, AC-16, AC-18, AC-28 |
| `sync/SyncEngine.kt` | `syncNow()`: send due actions in order (≤ 500, split on 413, stop on 401), record results and notices, then pull; backoff 2 s doubling to 5 min; triggers: start, foreground, after enqueue, network back, 5-minute timer while open; exposes `StateFlow<PlanState>` and `SyncStatus` | AC-14, AC-15, AC-16, AC-17 |
| `sync/PlanListeners.kt` | `PlanListener` registry, called after each change | AC-20 |
| `sync/TimeZoneWatch.kt` | compares `TimeZone.currentSystemDefault()` with the settings zone; enqueues `UpdatePlanSettings` | AC-19 |
| `setup/FirstStart.kt` | detects "no plan settings"; builds the first `PlanSettingsDto` from the answers, `UserSettings.DEFAULT` and the phone zone | AC-11 |
| `views/NextTask.kt` | which task is next; "Then:" task; done count | AC-22, AC-23 |
| `views/TodayModel.kt` | Now / At set times / Any time today / Done groups; calendar items (busy blocks with rest, fixed, open strip); load via `Planner.dayLoad`; push button visibility; "Earlier, not marked" | AC-25 … AC-28, AC-40 |
| `views/PushFlow.kt` | preview source choice (server after flushing the queue, local fallback after 3 s or offline), preview text parts, confirm, same-day undo (cancel pending or `UndoMoves` for the push's moves) | AC-28, AC-29 |
| `views/WeekModel.kt` | 7 day rows (count, load, birthdays); hand-move rules incl. the Anchored ask | AC-30, AC-31 |
| `views/Lists.kt` | waiting list (since when); expired list with reason from status and the latest move (`DoneByPassed`, `NearNextRepeat(nextDate)`, `NextRepeatArrived`) and filters (type, priority, reason, date range) | AC-32, AC-33 |
| `views/Moves.kt` | moved marks, history rows, reason and actor as keys for strings | AC-34, AC-38 |
| `views/Postpone.kt` | which postpone choices a task gets (Anchored, open for the day, fixed) and the action each sends | AC-24 |
| `views/TaskForm.kt` | add/edit form state from `Task.create` defaults per type, validation (title and day), recent titles, "Only this time" vs series | AC-36, AC-37 |
| `views/ViewPrefs.kt` | detail switches per view with the *Views* table defaults; start view; hidden views; interface `ViewPrefsSource` (phone now, server later, OQ-7) | AC-21, AC-35 |

View logic returns plain data and string *keys* (enums), never text, so the
screens pick the Danish words from resources (AC-42).

## `shared/ui` (AC-21 … AC-43 screens)

Package `app.stow.ui`. Thin view models (Lifecycle ViewModel) map
`shared/client` state to screen state; screens are stateless composables
that take that state, so they can be tested and reused by the helper app.

| Package | Screens | ACs |
| --- | --- | --- |
| `theme` | colours, type scale in `sp` (follows font size), calm images | AC-43 |
| `resources` | `composeResources/values/strings.xml` (Danish), plurals | AC-42 |
| `di` | Koin modules (client, view models); app shells pass base URL and platform pieces | — |
| `nav` | root: sign-in → setup → main; bottom bar, start view, hidden views; sync line; notices | AC-16, AC-17, AC-21 |
| `signin` | email, check mail, paste link, nickname | AC-5, AC-6, AC-7 |
| `setup` | day limits, school or work | AC-11 |
| `next` | Next view, Postpone sheet, Undo bar | AC-22 … AC-24, AC-39 |
| `today` | list, calendar, load bar, push screen, earlier-not-marked group | AC-25 … AC-29, AC-40 |
| `week` | rows, drag and drop, waiting list, expired list with filters, moved mark | AC-30 … AC-34 |
| `task` | add/edit sheet, task sheet, history | AC-36 … AC-39 |
| `settings` | view settings with live preview, plan settings, busy time, account, sign out | AC-9, AC-10, AC-35, AC-41 |
| `App.kt` | `StowApp()` composable; iOS `MainViewController()`; `handleOpenedUrl(url)` | AC-2, AC-3, AC-7 |

## App shells

- `apps/android`: `MainActivity` (`setContent { StowApp() }`), `Application`
  starting Koin, manifest with `android:allowBackup="false"` and data
  extraction rules that exclude everything, `usesCleartextTraffic="false"`
  for release, an App Links intent filter for `https://<domain>/sign-in`
  (OQ-1), base URL from a Gradle property into `BuildConfig`. `check`
  depends on `assembleDebug` so CI proves the app builds (AC-2). The
  release signing key stays in CI secrets (ADR-0013); no release build job
  in this slice.
- `apps/ios`: an Xcode project (SwiftUI `App` with a
  `UIViewControllerRepresentable` around `MainViewController()`), a build
  phase that runs `./gradlew :shared:ui:embedAndSignAppleFrameworkForXcode`,
  Associated Domains `applinks:<domain>` (OQ-1), `onOpenURL` →
  `handleOpenedUrl`, base URL in `Info.plist` from a build setting. No
  third-party tools (no CocoaPods, no XcodeGen). It can only be built on
  macOS, so its PR is checked by the owner or the macOS CI job.

## Server (only if the owner answers so)

- **OQ-1 (a):** `GET /.well-known/apple-app-site-association` and
  `GET /.well-known/assetlinks.json` built from new optional environment
  variables (Apple Team ID and bundle id; Android package and signing
  certificate SHA-256), absent → `404`; `GET /sign-in` serves a small fixed
  HTML page (kotlinx.html) that never echoes the token. The request log
  never logs the token (query values are already left out, slice 002
  AC-23).
- **OQ-2 (a):** `Action.PostponeToAnotherDay(clientActionId, taskId,
  repeatDate)` in `shared/api`; a planner function that places one
  occurrence by the push rules starting tomorrow, with a new move reason;
  the server action and its Anchored guard.
- **OQ-5 (a):** `Action.LetExpiredGo(clientActionId, taskId, repeatDate)`;
  the occurrence keeps its status, is marked dismissed, and leaves the
  list (a new `OccurrenceDto` field with a default, so older clients keep
  working).

## Test strategy

The sandbox cannot reach Google's Maven repository (OQ-13) and has no
macOS, so tests are placed where they can run:

| What | How | Runs in |
| --- | --- | --- |
| Sync engine, queue, local apply, session, time zone, first start | `commonTest` in `shared/client`, run on the JVM: Ktor `MockEngine` as a fake server (scripted answers per route, records requests), SQLDelight JVM driver in memory, a test clock, kotlinx-coroutines-test | sandbox and CI |
| View logic (next task, groups, week, lists, filters, postpone choices, push flow, form) | `commonTest` in `shared/client` with a small plan fixture builder like slice 001's `scenario { }` | sandbox and CI |
| API types moved to `shared/api` | JSON round trips; server route tests keep passing | sandbox and CI |
| Server additions (OQ-1, OQ-2, OQ-5) | Ktor `testApplication` against MariaDB, as slice 002 | sandbox (with a DB) and CI |
| Screens | Compose UI tests on the JVM target of `shared/ui` (`runComposeUiTest`): each screen with fixed state, checking texts from resources, visibility rules, clicks calling the right view-model function; detail defaults; live preview | CI only (Compose comes from Google's Maven) |
| Hard-coded strings, logging, tracking SDKs, dependency direction | JVM tests that scan `src/*Main` and the resolved dependency list, as slice 001 AC-22 | sandbox (client) and CI (ui, apps) |
| Token store, DB driver, backup flags | Android: unit tests (Robolectric is not in the table, so only manifest/config checks); iOS: `iosSimulatorArm64Test` for the Keychain store | CI (Android), macOS CI (iOS) |
| Android app builds | `:apps:android:assembleDebug` as part of `check` | CI |
| iOS app builds | `xcodebuild` on a macOS runner | macOS CI job (owner adds, T-33) |
| End to end | a Maestro flow in `e2e/maestro/` for the AC-46 walk-through (the task adds `e2e/` to the layout in `docs/architecture.md`), run by hand against a local server | manual; CI later |
| Real phones | AC-2, AC-3, AC-7, AC-44, AC-46 | manual, the owner |

A task whose tests can only run in CI is done when CI is green, not when
the sandbox is.
