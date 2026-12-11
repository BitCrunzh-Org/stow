# 002 — Plan

## Modules

```
shared/api   app.stow.api      common (jvm, android, ios, wasmJs); depends on domain
server       app.stow.server   JVM only; depends on domain, planner, api
infra/       Dockerfile, docker-compose.yml, .env.example (no secrets)
```

Libraries (all in the architecture table): Ktor server (Netty) 3, Exposed,
MariaDB Connector/J, HikariCP, Flyway + `flyway-mysql`, db-scheduler,
Jakarta Mail (Angus), kotlinx.serialization, SLF4J + Logback. Tests:
kotlin.test, JUnit 5, Kotest assertions, Ktor `testApplication`,
Testcontainers (MariaDB).

## `shared/api` (AC-12)

| File | Contents |
| --- | --- |
| `Dto.kt` | `TaskDto`, `OccurrenceDto`, `PlanSettingsDto`, `MoveDto`, `SignalDto`, `AccountDto` and mappers to and from `app.stow.domain` |
| `Actions.kt` | sealed `Action` (one subclass per AC-15 action) with `clientActionId`; `ActionResult` (`Applied` / `Rejected(reason)`); enum `RejectReason` |
| `Changes.kt` | `ChangeFeed(cursor, tasks, occurrences, moves, settings, tombstones)` |
| `Routes.kt` | route path constants shared by server and client |

## `server` (AC-1 … AC-24)

| Package | Responsibility | ACs |
| --- | --- | --- |
| `config` | `ServerConfig.fromEnv(env)`; secret values masked in `toString` | AC-2 |
| `db` | Flyway runner, Exposed tables, `Db` (HikariCP) | AC-3 |
| `auth` | link tokens, hashing (SHA-256 of 256-bit tokens), sessions, rate limits, Ktor `Authentication` provider (bearer + cookie) | AC-5 … AC-11 |
| `mail` | `Mailer` interface; `SmtpMailer` (Angus); fixed Danish link text from resources | AC-5 |
| `store` | per-user repositories (tasks, occurrences, settings, moves, actions, change log); every query is scoped by user id | AC-13, AC-19 |
| `actions` | `ActionService`: idempotency table, apply in order, map to domain/planner, rejection reasons, then `Planner.replan` | AC-14 … AC-18 |
| `sync` | change log with a per-user sequence; feed and snapshot | AC-19 |
| `jobs` | db-scheduler tasks: grace check and end of day per user | AC-22 |
| `routes` | `/health`, `/auth/*`, `/api/*` | AC-4, AC-13, AC-20, AC-21 |
| `logging` | request log plugin (method, route pattern, status, ms); Logback rolling config, 7 days | AC-23 |

"Now" comes from an injected `java.time.Clock`, so tests control time; the
planner still gets `Now` passed in.

The planner runs on the stored occurrences of the look-ahead window. The
server writes the result in one transaction together with the moves, the
signals and the change-log rows, so a client never sees half a re-plan.

## Test strategy

- `shared/api`: JSON round-trip tests in `commonTest`.
- `server`: integration tests with Ktor `testApplication` against MariaDB.
  A test base class starts MariaDB 11.4 with Testcontainers when Docker is
  available, or uses `STOW_TEST_DB_URL` when it is set, so the tests can also
  run where Docker is not (for example a local MariaDB). In CI, GitHub's
  Linux runners have Docker.
- Mail: a fake `Mailer` captures messages in route tests; `SmtpMailer` gets one
  test against a small SMTP stub written in the test itself (a plain socket
  server), so no library outside the architecture table is needed.
- AC-18: a test runs every action type and every job on a plan with Anchored
  occurrences and checks none of them moved (except after unanchor).
- AC-23: a test captures log output while creating and editing a task with a
  marker title and note and an email address, and checks the markers never
  appear; the same for error responses.
- AC-24: image build in CI (`docker build`); `docker compose up` is manual.
