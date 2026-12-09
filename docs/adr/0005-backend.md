# ADR-0005: Node + Hono API with PostgreSQL

**Status:** Proposed\
**Date:** 2026-12-09

## Context

The server runs the planner, checks helper permissions, sends sign-in links and
helper alerts, and stores tasks, plans and move history. It must be easy to
self-host (technical design §7) and run on one small server for the trial.

## Decision

- **API:** Hono on Node 24 LTS, with Zod schemas shared with the clients.
- **Database:** PostgreSQL 18 with Drizzle ORM and drizzle-kit migrations.
- **Jobs:** pg-boss, which stores jobs in the same Postgres, for re-planning
  ticks, end of day, alerts and quiet hours. No Redis or other service.
- **Mail:** Nodemailer over SMTP.

## Alternatives considered

- **Supabase (hosted or self-hosted):** sign-in, database and realtime in one,
  but self-hosting needs about ten containers and at least 4 GB RAM, which is
  heavy for families or small care organisations; the hosted service is a US
  company.
- **PocketBase or similar single-binary backends:** very easy to host, but the
  planner and permission rules would be written in Go or JavaScript hooks
  outside our TypeScript packages.
- **NestJS:** solid, but much more framework than a small API needs.
- **Ktor (Kotlin):** fits only if ADR-0002 goes to Kotlin.

## Consequences

The whole backend is two containers (API and Postgres) plus a reverse proxy.
We write sign-in, permissions and sync ourselves, with Better Auth for the
sign-in part (ADR-0009).
