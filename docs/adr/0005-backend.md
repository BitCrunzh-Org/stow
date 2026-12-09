# ADR-0005: Ktor server with MariaDB

**Status:** Proposed\
**Date:** 2026-12-09

## Context

The server runs the planner, checks helper permissions, sends sign-in links and
helper alerts, renders print pages, and stores tasks, plans and move history.
It must be easy to self-host (technical design §7) and run on one small
machine for the trial. The owner already runs MariaDB on the NAS that will
host the server ([ADR-0010](0010-hosting.md)).

## Decision

- **Server:** Ktor 3 on the JVM (JDK 21), sharing `domain`, `planner` and
  `api` with the clients.
- **Database:** MariaDB (11.4 LTS or newer) through Exposed with its MariaDB
  dialect, the MariaDB Connector/J driver and HikariCP. Schema migrations with
  Flyway (core plus the `flyway-mysql` module, which covers MariaDB).
- **Schema rules for MariaDB:** InnoDB tables, `utf8mb4` with an `_ci`/`_bin`
  collation chosen per column, timestamps stored as UTC `DATETIME(6)` and
  converted with kotlinx-datetime; no engine-specific features beyond what
  Exposed's MariaDB dialect supports, so tests and self-hosters see the same
  behaviour.
- **Jobs:** db-scheduler, which stores its jobs in the same MariaDB database,
  for re-planning ticks, end of day, alerts and quiet hours. No extra service.
- **Mail:** Jakarta Mail (Eclipse Angus) over SMTP.
- **Database user:** Stow gets its own database and a user with rights only to
  that database; it never uses the NAS's MariaDB root account.

## Alternatives considered

- **PostgreSQL:** the earlier proposal. Technically a fine fit, but the owner
  already runs and backs up MariaDB on the NAS; a second database server adds
  work without a real gain for the trial.
- **Spring Boot:** complete but heavy for a small API; Ktor is Kotlin-first
  and lighter.
- **Supabase or PocketBase:** sign-in and storage for free, but the planner
  and permission rules would live outside our Kotlin code, and Supabase is
  heavy to self-host.
- **SQLDelight on the server too:** one query tool everywhere, but Exposed is
  the more common choice with Ktor.
- **Quartz** for jobs: more setup than db-scheduler for the same result.

## Consequences

- The backend is one server container plus a reverse proxy; the database is
  the existing MariaDB on the NAS. For self-hosters the Compose file has an
  optional MariaDB service.
- Integration tests run against a real MariaDB of the same major version
  through Testcontainers, never an in-memory stand-in.
- MariaDB Connector/J is LGPL-2.1; we use it unmodified as a library, which
  the licence allows.
- Sign-in, permissions and sync are our own code.
