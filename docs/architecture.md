# Stow architecture

**Status:** Accepted by the owner (PR #6, 2026-12-09)\
**Last updated:** 2026-12-09

This file describes how Stow is built *now*. It is kept up to date: a PR that
changes the architecture updates this file in the same PR and adds or updates
a decision record in [`adr/`](adr/). Why each choice was made, and what else
was considered, lives in the decision records, not here.

What the app must do is defined in [`specs/000-product/`](../specs/000-product/).

## Overview

```
 iPhone / Android app ───┐                          ┌──> MariaDB (on the NAS)
 (Compose Multiplatform)  │                          │
                          ├──HTTPS──> Stow server ───┼──> Scheduler (re-planning, alerts)
 Helper web app ──────────┤          (Ktor, JVM)     │
 (Compose for Web, Wasm)  │                          ├──> SMTP mail (sign-in links, alerts)
                          │                          │
 Print pages ─────────────┘  (HTML rendered by Ktor) └──> APNs / FCM: content-free "sync" nudge

 Shared Kotlin modules: domain, planner, sync client, UI screens
 Apple Watch / Wear OS (later): thin apps fed by the phone app
```

| Part | What it is | Decision |
| --- | --- | --- |
| Language | Kotlin 2.5 everywhere except the thin Apple Watch UI | [ADR-0002](adr/0002-kotlin-multiplatform.md) |
| User app | Compose Multiplatform app for iPhone and Android, sharing UI and logic; first trial on Android only ([ADR-0017](adr/0017-iphone-postponed.md), Proposed) | [ADR-0003](adr/0003-compose-multiplatform-user-app.md) |
| Helper app | Compose Multiplatform for Web (Kotlin/Wasm), reusing the user screens | [ADR-0004](adr/0004-helper-web-app.md) |
| Backend | Ktor server on the JVM, MariaDB, Exposed, Flyway, db-scheduler | [ADR-0005](adr/0005-backend.md) |
| Planner | Pure, deterministic Kotlin module in common code; the server decides | [ADR-0006](adr/0006-shared-planner.md) |
| Offline and sync | SQLDelight on the phone, action queue up, change feed down | [ADR-0007](adr/0007-offline-sync.md) |
| Reminders | Local notifications on the device; push only as a content-free nudge, sent directly to APNs/FCM | [ADR-0008](adr/0008-reminders.md) |
| Sign-in | One-time email links implemented in Ktor, sessions in MariaDB | [ADR-0009](adr/0009-sign-in.md) |
| Hosting | Docker container on the owner's NAS in Denmark, with its MariaDB; self-hostable | [ADR-0010](adr/0010-hosting.md) |
| Watch | Thin watch apps (SwiftUI + shared Kotlin; Compose for Wear OS), later | [ADR-0011](adr/0011-watch-apps.md) |
| Print | Server-rendered HTML print pages from Ktor | [ADR-0012](adr/0012-print.md) |

## Repository layout

Gradle (Kotlin DSL) with a version catalog and the wrapper committed.

```
shared/domain        task model, statuses, permissions, presets   (commonMain, pure)
shared/planner       rule-based planner                            (commonMain, pure, deterministic)
shared/api           request/response types (kotlinx.serialization), shared by server and clients
shared/client        sync engine, Ktor client, SQLDelight store    (android, ios, wasmJs; jvm for tests, ADR-0014)
shared/ui            Compose Multiplatform screens, theme, strings (android, ios, wasmJs; jvm for tests, ADR-0014)
server               Ktor server, database, scheduler, mail, push nudges, print pages (JVM)
apps/android         Android app shell
apps/ios             Xcode project wrapping the shared framework
apps/helper-web      Wasm entry point and HTML page for the helper app; served under /helper by the server
apps/watch-ios       (later) SwiftUI watch app
apps/watch-wear      (later) Wear OS app
infra/               Docker Compose, backup scripts, self-hosting guide
```

Dependency rules: apps and `server` depend on `shared/*`, never the reverse;
`domain` and `planner` depend on nothing but the Kotlin standard library,
kotlinx-datetime and kotlinx-serialization, and do no I/O.

## How data flows

1. **Reading.** The phone keeps the user's plan for the look-ahead window in
   SQLite (SQLDelight) and pulls changes since its last cursor, and when a
   push nudge arrives. The helper web app keeps the plan in memory only, and
   asks for the helper's whole plan again about once a minute, in the
   background only while browser notifications are on
   (`specs/005-helper-web/plan.md`).
2. **Writing.** Every change is an *action* ("mark done", "postpone 15 min",
   "add task"). The phone queues actions while offline and sends them in order.
   The server checks permissions, applies the action, runs the planner, stores
   the new plan and the moves, and returns the changes.
3. **Re-planning.** The scheduler runs the planner when a day ends, when room
   appears, and, for users who want missed tasks re-planned the same day, when
   a slot passes its grace period.
4. **Reminders.** After each sync the phone reschedules its local
   notifications from the plan. No task text passes through Apple or Google.
5. **Helpers.** Helper requests go through the same API. Every response for a
   helper passes one serializer that removes private-task content.

## Privacy by design

- Accounts hold email and nickname only. No analytics SDKs, no crash reporter
  that sends data outside the host.
- Task text stays on the EU host and the user's own devices. Push payloads,
  emails and logs never contain it.
- Everything server-side runs from one Docker Compose file, so a care
  organisation or a family can self-host it.

## Toolchain and libraries

Main libraries. Smaller helpers are chosen in PRs and must be Apache-2.0, MIT,
BSD or similar, and must not send data to third parties.

| Purpose | Library | Licence |
| --- | --- | --- |
| Language | Kotlin 2.5 (Multiplatform: JVM, Android, iOS, Wasm) | Apache-2.0 |
| Build | Gradle 9.6 with Kotlin DSL and version catalog; JDK 21 | Apache-2.0 |
| UI | Compose Multiplatform (Android, iOS stable; web beta) | Apache-2.0 |
| Navigation, view models | JetBrains Navigation Compose and Lifecycle ViewModel for Multiplatform | Apache-2.0 |
| Dependency injection | Koin | Apache-2.0 |
| Strings and translations | Compose Multiplatform resources (Danish first) | Apache-2.0 |
| Dates and times | kotlinx-datetime | Apache-2.0 |
| Serialization | kotlinx.serialization (JSON) | Apache-2.0 |
| Coroutines | kotlinx.coroutines | Apache-2.0 |
| HTTP client | Ktor client | Apache-2.0 |
| Local database (phone) | SQLDelight | Apache-2.0 |
| Notifications | Platform APIs behind an expect/actual interface: UNUserNotificationCenter (iOS), NotificationManager + AlarmManager (Android), the browser's `Notification` (helper web app) | n/a |
| Server | Ktor server (Netty) | Apache-2.0 |
| Database access | MariaDB 11.4 LTS or newer, MariaDB Connector/J, Exposed, HikariCP | GPL-2.0 (server) / LGPL-2.1 (driver) / Apache-2.0 |
| Migrations | Flyway (community edition, with `flyway-mysql` for MariaDB) | Apache-2.0 |
| Scheduled and background jobs | db-scheduler (jobs stored in MariaDB) | Apache-2.0 |
| Mail | Jakarta Mail (Eclipse Angus) over SMTP | EPL-2.0 / GPL-2.0 with Classpath exception |
| Background sync (phone) | Android WorkManager (`androidx.work:work-runtime`); iOS `BackgroundTasks` (platform) ([ADR-0015](adr/0015-background-sync-before-push.md), Accepted) | Apache-2.0 / n/a |
| Push nudges | Pushy (APNs) and FCM HTTP v1 calls with the Ktor client; postponed until after the trial ([ADR-0015](adr/0015-background-sync-before-push.md)) | MIT / n/a |
| Task pictograms (images, not code) | Mulberry Symbols, a hand-picked subset bundled as Compose vector drawables ([ADR-0016](adr/0016-mulberry-pictograms.md)) | CC BY-SA 4.0 |
| HTML for print pages | kotlinx.html | Apache-2.0 |
| Logging (server) | SLF4J + Logback | MIT / EPL-1.0 |
| Tests | kotlin.test, JUnit 5 (JVM), Kotest assertions, Compose UI tests, Testcontainers (MariaDB), Maestro (phone end-to-end) | Apache-2.0 / EPL-2.0 / MIT |
| Lint and format | ktlint (via Spotless), detekt | MIT / Apache-2.0 |
| iPhone builds | Xcode on a macOS runner, fastlane to TestFlight | MIT |
| Android builds | Android Gradle Plugin 9 (KMP Android library plugin in the shared modules, built-in Kotlin in the app) and Android SDK on a Linux runner, signed release APK downloaded from the owner's server ([ADR-0013](adr/0013-android-in-trial.md)); Android targets are built only where an Android SDK is present ([ADR-0014](adr/0014-test-targets-and-android-switch.md)) | Apache-2.0 |
