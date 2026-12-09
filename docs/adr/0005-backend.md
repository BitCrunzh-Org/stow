# ADR-0005: Ktor server with PostgreSQL

**Status:** Proposed\
**Date:** 2026-12-09

## Context

The server runs the planner, checks helper permissions, sends sign-in links and
helper alerts, renders print pages, and stores tasks, plans and move history.
It must be easy to self-host (technical design §7) and run on one small server
for the trial.

## Decision

- **Server:** Ktor 3 on the JVM (JDK 21), sharing `domain`, `planner` and
  `api` with the clients.
- **Database:** PostgreSQL 18 through Exposed, with HikariCP; schema migrations
  with Flyway.
- **Jobs:** db-scheduler, which stores its jobs in the same Postgres, for
  re-planning ticks, end of day, alerts and quiet hours. No extra service.
- **Mail:** Jakarta Mail (Eclipse Angus) over SMTP.

## Alternatives considered

- **Spring Boot:** complete but heavy for a small API; Ktor is Kotlin-first
  and lighter.
- **Supabase or PocketBase:** sign-in and storage for free, but the planner
  and permission rules would live outside our Kotlin code, and Supabase is
  heavy to self-host.
- **SQLDelight on the server too:** one query tool everywhere, but Exposed is
  the more common choice with Ktor and Postgres.
- **Quartz** for jobs: more setup than db-scheduler for the same result.

## Consequences

The backend is two containers (server and Postgres) plus a reverse proxy.
Sign-in, permissions and sync are our own code.
