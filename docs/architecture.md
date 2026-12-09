# Stow architecture

**Status:** Proposed, waiting for the owner's approval\
**Last updated:** 2026-12-09

This file describes how Stow is built *now*. It is kept up to date: a PR that
changes the architecture updates this file in the same PR and adds or updates
a decision record in [`adr/`](adr/). Why each choice was made, and what else
was considered, lives in the decision records, not here.

What the app must do is defined in [`specs/000-product/`](../specs/000-product/).

## Overview

```
 iPhone / Android app ──┐                         ┌──> PostgreSQL
 (Expo, React Native)   │                         │
                        ├──HTTPS──> Stow API ─────┼──> Job runner (re-planning, alerts)
 User web app ──────────┤          (Node + Hono)  │
 (same Expo app, web)   │                         ├──> SMTP mail (sign-in links, alerts)
                        │                         │
 Helper web app ────────┘                         └──> APNs / FCM: content-free "sync" nudge
 (React + Vite)

 Apple Watch / Wear OS (later): thin native apps fed by the phone app
 Print: print layout in the web apps (browser print or PDF)
```

| Part | What it is | Decision |
| --- | --- | --- |
| Language | TypeScript (strict) for all code except native watch apps | [ADR-0002](adr/0002-typescript.md) |
| User app | One Expo (React Native) app for iPhone, Android and web | [ADR-0003](adr/0003-expo-user-app.md) |
| Helper app | React + Vite single-page web app | [ADR-0004](adr/0004-helper-web-app.md) |
| Backend | Node + Hono API, PostgreSQL, Drizzle ORM, pg-boss jobs | [ADR-0005](adr/0005-backend.md) |
| Planner | Pure, deterministic TypeScript package; server is the authority | [ADR-0006](adr/0006-shared-planner.md) |
| Offline and sync | Local SQLite on the phone, action queue up, change feed down | [ADR-0007](adr/0007-offline-sync.md) |
| Reminders | Local notifications on the device; push only as a content-free nudge, sent directly to APNs/FCM | [ADR-0008](adr/0008-reminders.md) |
| Sign-in | Email link (magic link) with Better Auth, sessions in Postgres | [ADR-0009](adr/0009-sign-in.md) |
| Hosting | One Docker Compose stack; trial on Hetzner Cloud, Germany; self-hostable | [ADR-0010](adr/0010-hosting.md) |
| Watch | Native, thin watch apps (SwiftUI, Compose for Wear OS), later | [ADR-0011](adr/0011-watch-apps.md) |
| Print | Print layouts in the web apps; server PDF only if needed | [ADR-0012](adr/0012-print.md) |

## Repository layout

```
packages/domain      task model, statuses, permissions, presets (pure TS)
packages/planner     rule-based planner (pure TS, deterministic)
packages/api-client  typed client and shared request/response schemas (Zod)
packages/i18n        translation files, Danish first
apps/api             HTTP API, database, jobs, mail, push nudges
apps/mobile          Expo app: iPhone, Android, user web
apps/helper-web      React + Vite helper app
apps/watch-ios       (later) SwiftUI watch app
apps/watch-wear      (later) Wear OS app
infra/               Docker Compose, backup scripts, self-hosting guide
```

Dependency rules: apps depend on packages, never the reverse; apps never
import each other; `domain` and `planner` do no I/O.

## How data flows

1. **Reading.** Each client keeps the user's plan for the look-ahead window.
   The phone stores it in SQLite; web apps keep it in memory. Clients pull
   changes since their last cursor and on a push nudge.
2. **Writing.** Every change is an *action* ("mark done", "postpone 15 min",
   "add task"). The phone queues actions while offline and sends them in order.
   The server checks permissions, applies the action, runs the planner, stores
   the new plan and the moves, and returns the changes.
3. **Re-planning.** The job runner calls the planner when a slot passes its
   grace period, when a day ends, and when room appears. Results reach the
   phone through the next sync.
4. **Reminders.** After each sync the phone reschedules its local
   notifications from the plan. No task text passes through Apple or Google.
5. **Helpers.** Helper requests go through the same API. Every response for a
   helper passes one serializer that removes private-task content.

## Privacy by design

- Accounts hold email and nickname only. No analytics SDKs, no crash reporter
  that sends data outside the host.
- Task text stays on the EU host and the user's own devices. Push payloads,
  emails and logs never contain it.
- Everything runs from one Docker Compose file, so a care organisation or a
  family can self-host it.

## Libraries

Main libraries. Smaller helpers are chosen in PRs and must be MIT, Apache-2.0,
BSD or similar, and must not send data to third parties.

| Purpose | Library | Licence |
| --- | --- | --- |
| Monorepo, package manager | pnpm workspaces | MIT |
| Language, type check | TypeScript (strict) | Apache-2.0 |
| Tests | Vitest; React Native Testing Library; Playwright (web); Maestro (phone end-to-end) | MIT / Apache-2.0 |
| Lint, format | ESLint, Prettier | MIT |
| Shared schemas and validation | Zod | MIT |
| User app | Expo SDK 58, React Native 0.88, Expo Router | MIT |
| Local storage (phone) | expo-sqlite + Drizzle ORM | MIT / Apache-2.0 |
| Notifications (phone) | expo-notifications (local scheduling, action buttons) | MIT |
| Gestures, drag in week view | react-native-gesture-handler, react-native-reanimated | MIT |
| Server state in clients | TanStack Query | MIT |
| Helper web app | React, Vite, TanStack Router | MIT |
| Translations | i18next, react-i18next | MIT |
| Dates and time zones | date-fns, @date-fns/tz (apps only; packages use plain local dates) | MIT |
| HTTP API | Hono on Node 24 | MIT |
| Database | PostgreSQL 18, Drizzle ORM and drizzle-kit migrations | PostgreSQL / Apache-2.0 |
| Background jobs | pg-boss (jobs stored in Postgres, no extra service) | MIT |
| Sign-in | Better Auth with the magic-link plugin | MIT |
| Mail | Nodemailer over SMTP (any provider, EU by default) | MIT-0 |
| Push nudges | Direct APNs (HTTP/2) and FCM HTTP v1 calls | n/a |
| Phone builds | EAS Build and EAS Update (Expo's services), or local builds for self-builders | Service |
