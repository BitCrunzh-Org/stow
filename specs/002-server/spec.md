# 002 — Server: API, database, sign-in and sync

**Design:** `specs/000-product/technical-design.md` §3, §6, §7, §8, §10 phase 3; `docs/architecture.md` ("How data flows"); ADR-0005, ADR-0007, ADR-0009, ADR-0010\
**Depends on:** slice 001 (planner core, done)\
**Product specs:** `spec-tasks-and-replanning.md` (*Tasks*), `spec-views-and-reminders.md` (*Views*), `spec-helpers.md` (*Helpers*)

## Goal

Build the Stow server and the shared API types so that a signed-in user's
tasks live in MariaDB, every change arrives as an action, the server re-plans
with the slice 001 planner after each change and on its own schedule, and a
client can pull everything that changed since its last sync. When this slice
is done, the phone app slice can be built against a real server.

## In scope

- `shared/api`: request, response and action types (kotlinx.serialization),
  shared by the server and the later clients.
- `server`: Ktor on the JVM, configuration, health check, MariaDB schema with
  Flyway, Exposed, email-link sign-in and sessions, the action endpoint, the
  change feed, push preview, move history, scheduled re-planning with
  db-scheduler, privacy-safe request logs.
- `infra/`: Dockerfile for a multi-arch image (amd64 and arm64) and a Docker
  Compose file with an optional MariaDB service.

## Out of scope

- Helpers, invitations and the permission model: phase 6. The schema and the
  routes are built so a helper check can be added in one place, but no helper
  route exists yet.
- Push nudges (APNs, FCM) and helper alerts by email: phase 5 and 6.
- The client sync engine, SQLDelight and the phone app: the next slice.
- Subtasks, completion statistics, print pages: later slices.
- Account deletion, data export and the consent screen: phase 7 (trial polish).
- Publishing the image to GHCR: a workflow change, done by the owner in a
  separate PR (`.github/` is owner-only).
- Backups of the NAS database: set up by the owner on the NAS (design §7).

## Privacy rules that apply (design §8)

1. Accounts hold email and nickname only.
5. No task text leaves the host: not in emails, logs or error messages.
6. Logs contain no task text, notes or emails. Request logs are kept 7 days.
8. Secrets never go in the repository; all of them come from the environment.

Rule 3 (permissions on the server) applies in phase 6; here every route
checks that the data belongs to the signed-in user (AC-13).

## Acceptance criteria

### Build and configuration

- **AC-1** `./gradlew check` builds and tests `shared/api` (all targets) and
  `server` (JVM). Server integration tests run against a real MariaDB 11.4 in
  the CI `build` job (ADR-0005: never an in-memory stand-in). *(ADR-0005)*
- **AC-2** The server reads all configuration from environment variables:
  database URL, user and password, SMTP host, port, user and password, sender
  address, public base URL, and the rate limits (AC-9). If a required
  value is missing it stops at start-up with a message that names the
  variable, and never prints a secret's value. *(design §8.8; ADR-0010)*
- **AC-3** Flyway migrations create the full schema in an empty database.
  Running them again changes nothing. Tables are InnoDB with `utf8mb4`;
  timestamps are stored as UTC `DATETIME(6)`. *(ADR-0005)*
- **AC-4** `GET /health` answers 200 with the server version and whether the
  database is reachable, and contains no user data. *(ADR-0010)*

### Sign-in and accounts

- **AC-5** `POST /auth/link` with an email address always gives the same
  answer, whether or not the address already has an account, so nobody can
  tell which addresses have accounts. Unless a rate limit is hit (AC-9), the
  server sends one email with a sign-in link (sign-up is open, AC-11). The email holds the link and a
  fixed text, nothing about the user's plan. *(ADR-0009; Helpers "Data kept
  about helpers"; design §8.5)*
- **AC-6** A sign-in link holds a random 256-bit token. The server stores only
  its hash. It works once, and only within 15 minutes. An expired, used or
  unknown token gives the same error. *(ADR-0009)*
- **AC-7** The first time a link is used for a new address, an account is
  created with that email and a nickname the user gives. An account holds
  only email, nickname and when it was created. *(design §8.1)*
- **AC-8** Using a link starts a session: a random token, stored only as a
  hash. The phone sends it as a bearer token; the web app gets it as an
  HttpOnly, Secure, SameSite cookie. A session ends after 90 days without
  use; each use extends it. Signing out ends that session at once. *(ADR-0009;
  owner answer to [#46](https://github.com/BitCrunzh-Org/stow/issues/46))*
- **AC-9** Link requests are rate-limited per email address and per IP
  address; a request over the limit gets 429 and sends no email. Defaults: 5
  per address and 20 per IP address per hour, set in config. The per-address
  count includes every request, whether or not the address has an account,
  so a 429 reveals nothing about which addresses have accounts
  (AC-5). *(ADR-0009)*
- **AC-10** A signed-in user can read their own account (email, nickname) and
  change their nickname. *(design §8.1)*
- **AC-11** Sign-up is open: any email address can request a link and create
  an account (AC-7), within the AC-9 rate limits. *(owner answer to
  [#45](https://github.com/BitCrunzh-Org/stow/issues/45))*

### Data, actions and re-planning

- **AC-12** `shared/api` defines the JSON types for tasks, occurrences, plan
  settings (settings, day limits, waking hours, busy time), moves, signals,
  actions, action results and the change feed. Every type survives a JSON
  round trip unchanged, and the server and clients use the same types.
  *(architecture "Repository layout")*
- **AC-13** Every `/api` route needs a valid session. A user can only read and
  change their own data: an id that belongs to another user gives 404, the
  same as an id that does not exist. *(design §8.3)*
- **AC-14** A client sends changes as a list of actions to `POST /api/actions`.
  Each action has an id chosen by the client. The server applies them in the
  order sent. Sending an action again with the same id gives the same result
  and does not apply it twice. *(ADR-0007)*
- **AC-15** These actions exist, each doing what the *Tasks* spec says:
  add, edit and delete a task; mark an occurrence done or skipped, also late
  up to the late-marking limit (7 days); postpone a reminder by 15, 30 or 60
  minutes (the task keeps its slot and re-planning waits until the grace
  period after the postponed time); move by hand to any day, also over
  capacity; unanchor; push the rest of today; undo one or more moves;
  re-plan an expired task by hand (only this time: the re-planned
  occurrence ignores its Done by date, and the task and its later repeats
  keep their Done by date; owner, 2026-12-11, #57); change plan settings,
  day limits, waking hours and busy time. *(Tasks: Task fields, Push the
  rest of the day, manual moves and history, Expired tasks; Views:
  Postpone)*
- **AC-16** An action that no longer applies, such as Done on a deleted task
  or a hand move of an Anchored task, is rejected with a reason code that the
  app turns into plain words. It changes nothing, and the actions after it
  are still applied. *(ADR-0007 "Conflicts"; Tasks "Anchor icon")*
- **AC-17** After each batch of accepted actions the server runs the planner
  for that user with "now" in the user's time zone and stores the new
  occurrences, the moves with their reason and who made them, and the
  signals. The user's time zone (an IANA name such as `Europe/Copenhagen`) is
  a plan setting, not account data. The phone sends it, and a change of zone
  on the phone updates it through the settings action (AC-15). *(design §3,
  §5; owner answer to [#44](https://github.com/BitCrunzh-Org/stow/issues/44))*
- **AC-18** No server code path moves an Anchored occurrence. Only the
  unanchor action changes it, after which it is an ordinary task. *(CLAUDE.md
  hard gate; Tasks "Anchor icon")*

### Sync

- **AC-19** `GET /api/changes?since=<cursor>` returns everything that changed
  for the user after that cursor (tasks, occurrences, moves, settings, and
  deletions as tombstones) plus a new cursor. With no cursor it returns the
  full plan for the look-ahead window. Each user's cursor only grows, and a
  client that pulls twice with the same cursor gets the same data.
  *(ADR-0007; architecture "How data flows")*
- **AC-20** `GET /api/push-preview` returns what pushing the rest of today
  would do, without saving anything. *(Tasks "Push the rest of the day")*
- **AC-21** `GET /api/tasks/{id}/moves` returns the task's full move history:
  old day, new day, reason and who made it. *(Tasks "Undo and move history")*

### Scheduled re-planning

- **AC-22** Without any client action, the server re-plans a user when the
  user's day ends and, for occurrences that are re-planned the same day
  (001 AC-11), when a fixed-time one passes its grace period, both in the user's time
  zone. The result shows up in the change feed. Jobs
  are stored in MariaDB, so a restart does not lose or repeat them.
  *(design §3; Tasks "When a task is re-planned"; ADR-0005)*

### Privacy and operations

- **AC-23** Request logs hold the method, the route pattern, the status and
  the time taken. They never hold request or response bodies, query values,
  email addresses, tokens or task text. Error responses never echo task text.
  Log files roll over daily and are kept 7 days. *(design §8.5, §8.6)*
- **AC-24** `infra/` builds one image for amd64 and arm64 that runs the server
  as a non-root user, and a Compose file starts it with an optional MariaDB
  service. *Manual:* `docker compose up` on a machine with Docker gives a
  healthy `/health`. *(ADR-0010; design §7)*

## Open questions

None. #44, #45 and #46 were answered by the owner on 2026-12-11.
