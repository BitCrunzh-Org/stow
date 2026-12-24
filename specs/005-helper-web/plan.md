# 005 — Plan

## Modules

```
shared/domain    app.stow.domain.helper   permissions, presets, action rules, alert rules (pure)
shared/planner   app.stow.planner         load with private share, completion statistics (pure)
shared/api       app.stow.api.helper      HelperPlan, connection, invitation, alert, activity, helper-only actions
server           app.stow.server.helper   invitations, connections, serializer, actions, activity, alerts, routes
shared/client    app.stow.client.helper   HelperApi, HelperSession, in-memory plan, view logic
shared/ui        app.stow.ui.helper       the six areas; app.stow.ui.helpers: the phone's Helpers screens
apps/helper-web  app.stow.helperweb       Wasm entry point, HTML host page, browser notifications
```

No new library is expected. The JetBrains Compose and Ktor client Wasm
artifacts already in the architecture table are enough; if the spike finds
otherwise it needs an ADR first. `docs/architecture.md` is updated by the task
that adds `apps/helper-web` (module, `/helper`, polling).

## Rules (`shared/domain`, `shared/planner`)

| Type | What | AC |
| --- | --- | --- |
| `Permission` | `SEE_PLAN, SEE_HISTORY, GET_ALERTS, ADD_TASKS, EDIT_ADDED, EDIT_ALL, MOVE_TASKS, ANSWER_SLIDING, MARK, CHANGE_CAPACITY, CHANGE_SETTINGS, PUSH_DAY` | AC-10 |
| `PermissionPreset` | the four columns of the *Helpers* table, as sets | AC-10 |
| `HelperAccess` | permissions, setup rights until, paused until; `effective(now): Set<Permission>`, empty while paused | AC-14, AC-15 |
| `HelperRules` | `allows(action, access, taskFacts): Boolean`; `taskFacts` = added by this helper, private, Anchored, moves day or time | AC-10, AC-29 … AC-34 |
| `DayShare` | total and private part of energy and count, from `dayLoad` | AC-18 |
| `CompletionStats` | counts per series, week and type for a date range | AC-26 |
| `AlertRules` | which alerts a plan change or the time gives, and which no longer hold | AC-35, AC-36 |

A new action type must be named in `HelperRules` (exhaustive `when`, no
`else`), so it cannot reach helpers by accident.

## The helper's data (`HelperPlan`)

The helper does **not** get the user's change feed. `GET /api/helper/plan`
returns the whole view each time, built by `HelperSerializer` from the stored
plan: shared tasks and their occurrences, moves, `DayShare` per day,
statistics, busy time through `forHelper`, the user's view settings, alerts
and the connection. Reason: with a feed, a task that turns private, or a
permission taken away, would need its own tombstones, and a mistake would
leave private text in the browser. A whole answer has no such state. The plan
is small (50 to 150 tasks). An `ETag` keeps the once-a-minute poll cheap.

- "User's view" reuses the phone's pure view models. Their load comes from
  occurrences, which lack private tasks here, so the models get the server's
  `DayShare` level instead.
- `HelperPlan` has its own DTOs with no `private` field.
- "See what <helper> sees" calls `GET /api/helpers/preview`, which runs the
  same serializer for the user's own connection.

## Server

| Route | Who | AC |
| --- | --- | --- |
| `POST/DELETE /api/helpers/invitation`, `GET /api/helpers`, `PATCH /api/helpers/connection`, `POST …/pause`, `…/setup`, `…/requests/{id}`, `DELETE …/connection` | user | AC-6, AC-8, AC-11 … AC-16 |
| `GET /api/helpers/preview`, `/activity`, `/alerts`, `/proposals` | user | AC-12, AC-13, AC-40 |
| `POST /api/helper/invitation` (token and code), `POST /api/helper/answer`, `GET /api/helper/connection` (waiting, connected or neither; what changed), `POST /api/helper/requests`, `POST /api/helper/connection/seen` (the change has been shown), `DELETE /api/helper/connection`; both `DELETE …/connection` with `?ended=<id>` only confirm that the note about an ended connection has been shown | helper | AC-7, AC-8, AC-11, AC-16 |
| `GET /api/helper/plan`, `POST /api/helper/actions`, `GET /api/helper/push-preview`, `POST /api/helper/handled`, `PATCH /api/helper/alert-settings` | helper | AC-17 … AC-39 |
| `GET /helper`, `/helper/*` | anyone | AC-2, AC-3 |

- **One gate.** All `/api/helper` plan routes sit under one route plugin that
  loads the connection, refuses when there is none or it is paused, and hands
  the handler a `HelperAccess`. Handlers never see an account id without it.
- **Actions.** `ActionService` gets the one who acts (`User` or
  `Helper(connection)`). For a helper it re-reads the connection inside the
  same transaction and checks `HelperRules` before applying. Stored results
  are kept under the helper's own account id, so ids never clash with the
  phone's. New `RejectReason.NOT_ALLOWED`; `ActorDto` gains `HELPER`.
- **Busy time.** The server puts the user's private blocks back into a
  helper's `UpdatePlanSettings` before saving, and ignores its time zone.
- **Migrations** (from `V11`; the next free number when each task merges):
  helper connections, invitations and requests; `added_by_helper` on tasks
  and the helper on moves; activity and proposals; alerts and alert settings.
  Activity and alerts store the text as shown, so they still read right after
  a title change. The serializer drops alerts of tasks that are private now.
- **Tokens.** Invitation tokens are stored hashed like sign-in tokens, the
  code hashed with the token as salt, with a counter of wrong tries.
  Invitation and web sign-in links carry the token after `#`, which browsers
  do not send to servers or in `Referer`. `/helper` is not in the phone app's
  link files, so those links stay in the browser.
- **Web session.** `LinkRequest` and `SessionRequest` get a `web` flag; a web
  answer sets the cookie and leaves the token out of the body. Requests with
  the cookie that change something must carry this server's `Origin`.
- **Alerts.** Signals and check-in answers make alerts in the transaction
  that stores them. A db-scheduler job per connection handles Late and email
  times, next to `ReplanJobs`. Mail goes through the existing `Mailer` after
  commit; an alert records when it was mailed.
- **Page.** Files are built by the `apps/helper-web` distribution and copied
  into the server image. Headers: a content security policy with only this
  host, plus `wasm-unsafe-eval`; `Referrer-Policy: no-referrer`; no framing.
  `fontFallbackUrl = null` in `ComposeViewport`, with the app's own fonts.

## Test strategy

- Pure rules: a table test of every preset against every action (AC-10), in
  `shared/domain` and `shared/planner` common tests.
- Server: integration tests with MariaDB. Every helper route is tested with
  no connection, paused, ended and each preset. The marker test (AC-17) lists
  all helper routes from the routing tree, so a new route is covered.
- Screens: Compose tests on the JVM, as in slice 003.
- Web entry point: Wasm tests in headless Chrome in CI, and a check of the
  built page for requests to other hosts.
- Real browsers, screen reader and email: manual (AC-1, AC-46).
