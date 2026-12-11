# 002 — Tasks

Each task is one PR. Test-writer first, then implementer.

- [x] **T-1 Server skeleton** — `shared/api` and `server` modules, version
      catalog entries, Ktor app, `ServerConfig.fromEnv`, `/health`, the
      MariaDB test base. *(AC-1, AC-2, AC-4)*
- [x] **T-2 Schema** — Flyway migrations and Exposed tables for accounts,
      sessions, link tokens, tasks, occurrences, plan settings, moves,
      signals, applied actions and the change log. *(AC-3)*
- [x] **T-3 API types** — DTOs, actions, change feed, mappers, JSON
      round trips. *(AC-12)*
- [x] **T-4 Sign-in links and mail** — link request, tokens, rate limits,
      sign-up rule, `Mailer` and `SmtpMailer`. *(AC-5, AC-6, AC-9, AC-11)*
- [x] **T-5 Accounts and sessions** — redeem link, create account, bearer
      and cookie sessions, sign out, `/api/me`, user scoping. *(AC-7, AC-8,
      AC-10, AC-13)*
- [x] **T-6 Action endpoint** — ordering, idempotency, rejection reasons,
      task add, edit and delete. *(AC-14, AC-16, part of AC-15)*
- [x] **T-7 Plan actions and re-planning** — the remaining AC-15 actions
      and running the planner after each batch, with the Anchored guard.
      *(AC-15, AC-17, AC-18)*
- [ ] **T-7a Re-plan expired, only this time** — the re-planned occurrence
      ignores its Done by date; the task keeps it (#57). Also: time zones
      must be IANA region names, and a plan action before any plan settings
      exist is rejected as NOT_APPLICABLE, not TASK_NOT_FOUND (PR #56
      review). *(AC-15, AC-16, AC-17)*
- [ ] **T-8 Change feed** — change log, cursor, snapshot, tombstones.
      *(AC-19)*
- [ ] **T-9 Push preview and move history** — *(AC-20, AC-21)*
- [ ] **T-10 Scheduled re-planning** — db-scheduler jobs for the grace
      period and end of day. *(AC-22)*
- [ ] **T-11 Private logs** — request log plugin, Logback rolling config,
      log and error tests. *(AC-23)*
- [ ] **T-12 Image and Compose** — Dockerfile, Compose file, `.env.example`,
      self-hosting notes. The notes say the server must only be reachable
      through the reverse proxy: the per-IP sign-in limit (AC-9) trusts the
      rightmost `X-Forwarded-For` entry, which a client could forge if it
      reached the server directly. *(AC-24)*
