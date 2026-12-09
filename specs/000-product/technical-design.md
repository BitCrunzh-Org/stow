# Stow trial prototype: technical design

**Status:** Draft, waiting for the owner's approval\
**Version:** 0.1\
**Date:** 2026-12-09\
**Source:** the technical plan doc https://claude.ai/artifact/FRKJTf62YnDcdPu4v5ShuR

This is the product spec for the code in this repository. It is owned by the
human (bitcrunzh). Agents may propose changes only in a PR labelled
`spec-change`.

The behaviour of the app is defined by three reviewed product specs in this
folder. This document says how they are built.

| Spec | File |
| --- | --- |
| Tasks and re-planning | [`spec-tasks-and-replanning.md`](spec-tasks-and-replanning.md) |
| Helpers | [`spec-helpers.md`](spec-helpers.md) |
| User views and reminders | [`spec-views-and-reminders.md`](spec-views-and-reminders.md) |

The specs use the old working name "Huske". In code and UI the name is Stow
(working name). Danish UI words from the specs are kept, such as
"Udsæt" for Postpone and "Forankret" for Anchored.

------------------------------------------------------------------------

## 1. Purpose

Build the V1 trial prototype of Stow: a planning aid for neurodivergent people
and people with PTSD that re-plans undone tasks automatically, based on each
day's energy and task capacity. V1 is a one-week trial with two testers (a
user with PTSD and a helper, and an autistic user without a helper).

## 2. Scope of the trial build

| Area | In the trial build | Left for later |
| --- | --- | --- |
| Tasks | 5 types + busy time, energy 1 to 3, priority, Anchored, repeats, Done by, subtasks, per-task auto-move and "if not done" | Pictograms (ARASAAC), photos on tasks |
| Time modes | Fixed time, open for the day | Context-aware (location, home detection) |
| Planning | Rule-based planner (§5), re-plan after the grace period, waiting list, push rest of day, cancel near next repeat, ask after 3 moves, move history with undo, completion statistics | Constraint solver, capacity review over weeks |
| User app (iPhone) | Next, Today (list and calendar), Week, waiting list, Postpone, detail settings per view, morning note, follow-up levels | Widgets, Watch app, print, simplified visual mode |
| Reminders | Local notifications with Done and Postpone (§6) | SMS, haptic patterns, Control Center |
| Helper web app | Invite and permissions, setup rights, Attention, Plan, User's view, Statistics, Tasks, Connection; alerts by email and browser notification | Helper phone app, several helpers per user |
| Accounts | Email + nickname, sign-in by email link | Children and the handover at 13, optional E2E for private tasks |
| Trial support | In-app feedback button, consent screen, Danish texts, usage log | English, Android |

## 3. Architecture

> The maintained architecture is [`docs/architecture.md`](../../docs/architecture.md),
> with decisions in [`docs/adr/`](../../docs/adr/). Where they differ from §3, §4,
> §6 or §7 here, the architecture file and accepted ADRs win.

```
iPhone app (Expo) ──HTTPS──┐
                           ├──> API server (Node + Hono) ──> PostgreSQL
Helper web app (React) ────┘          │            │
                                      │            └──> EU email provider (sign-in links, alerts)
                                      └──> Apple push service: content-free "sync" nudge
```

- The server runs the planner whenever a task changes, a slot passes its grace
  period, or the day ends. It saves the result and the move history.
- The phone keeps a copy of the user's plan (SQLite) and schedules its own local
  notifications from it. It works offline and syncs when back online.
- The planner package is pure TypeScript and runs unchanged on server and
  phone, so the phone can preview a re-plan (for example "Push the rest of
  today") before the server confirms it.

## 4. Stack and repository layout

- TypeScript everywhere, strict mode. Node 24 LTS. pnpm workspaces.
- `packages/domain` — task model, statuses, permissions, presets. Pure TS, no I/O.
- `packages/planner` — the rule-based planner (§5). Pure TS, depends only on
  `domain`. No clock reads, no randomness: time is passed in.
- `apps/api` — Hono HTTP API, Drizzle ORM, PostgreSQL 18, scheduled jobs.
- `apps/mobile` — Expo SDK 58 (React Native 0.88), Expo Router,
  expo-notifications, expo-sqlite.
- `apps/helper-web` — React + Vite, served by the API host.
- Tests: Vitest for packages and API; React Native Testing Library for mobile
  screens; Playwright for helper web flows where needed.
- Lint and format: ESLint + Prettier. Type check with `tsc --noEmit`.

## 5. Planner

Rule-based greedy placement, exactly as in the tasks spec ("Automatic
re-planning", "Making room", "Waiting list", "Push the rest of the day").

- Input: the user's tasks and occurrences, capacity per weekday, waking hours,
  busy time, settings, and "now". Output: a new plan plus a list of moves, each
  with a reason (automatic, push, by hand, made room for X).
- Every move the planner makes must be explainable by one rule. The reason is
  stored with the move and shown to the user.
- Anchored tasks are never moved by the planner. Hand-placed tasks and tasks on
  today are never moved aside for another task.
- Defaults from the decided questions: grace 60 min, waking hours 08:00–22:00,
  look-ahead 14 days, cancel near next repeat on at 2 days, ask after 3 moves,
  late marking up to 7 days back, High may make room when its nearest slot is
  more than 2 days away.
- The planner is deterministic: the same input always gives the same output.

## 6. Reminders and notifications

- Reminders are local notifications scheduled on the phone from the synced
  plan, with Done and Postpone (Udsæt) actions.
- The server sends Apple push messages only as content-free "plan changed,
  sync now" nudges. No task text, title or time goes through Apple's servers.
- Lock-screen text follows the views spec: private tasks read "A private task";
  the user can hide all titles.
- Helper alerts go to the helper view, by email and by browser notification.
  Email and notifications only say "Something in <nickname>'s plan may need
  you" with a link. No task text in an inbox or a push payload.

## 7. Hosting

- Trial host: Hetzner Cloud, Germany. One VM runs API, PostgreSQL and the
  helper web app via Docker Compose.
- Self-hosting: the same `docker compose up` with a domain and an SMTP account,
  documented in the repo.
- Backups: nightly encrypted database dump to storage in Germany, kept 14 days.
- Email: an EU mail provider (for example Brevo, France) or any SMTP server.

## 8. Privacy and data rules (hard boundaries)

These are blocking rules for every PR.

1. **Data minimisation.** Accounts hold email and nickname only. No diagnosis,
   health questions, location, contacts or analytics SDKs.
2. **Private tasks.** No API response, log, alert, email, push payload or
   statistic visible to a helper may contain a private task's title, time,
   type or note. Helpers see only the private share of a day's load.
3. **Permissions are enforced on the server** for every helper request, using
   the permission model in the helpers spec. Hiding a button is not enough.
4. **A helper can never grant themselves anything,** change permissions,
   delete the user's account or export the user's data.
5. **No task text leaves the EU host** except to the user's own phone: not in
   push payloads, emails, logs, error reports or third-party services.
6. **Logs** contain no task text, notes or emails. Request logs are kept 7 days.
7. **Third-party services** are EU-based or self-hostable. Adding a new external
   service is a `spec-change`.
8. **Secrets** never go in the repository.

## 9. Distribution

- iPhone builds go to testers through TestFlight, built with EAS Build. This
  needs an Apple Developer Program membership.
- Text and layout fixes during the trial may ship as Expo over-the-air updates.
- The helper web app is a normal web address.

## 10. Build phases

1. Repo skeleton, CI, empty apps that build.
2. Task model and planner, with a readable list of rule tests.
3. API, database, sign-in, sync.
4. iPhone app views.
5. Reminders and follow-up.
6. Helper web app and alerts.
7. Trial polish: feedback button, consent screen, usage log, self-hosting guide.
8. Owner dogfooding.

**Trial gate:** no build goes to testers until the owner has used it himself
and recorded the result in `specs/trial-readiness.md`. Agents never fill in
that file.

## 11. Open questions

- Apple Developer account: personal or company.
- Hosting: confirm Hetzner Cloud.
- Domain name for the helper app and email.
- Target week for the trial.
- How much the owner wants to read or change the code himself.
