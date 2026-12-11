# 002 — Tasks

Each task is one PR. Test-writer first, then implementer.

- [ ] **T-1 Server skeleton** — `shared/api` and `server` modules, version
      catalog entries, Ktor app, `ServerConfig.fromEnv`, `/health`, the
      MariaDB test base. *(AC-1, AC-2, AC-4)*
- [ ] **T-2 Schema** — Flyway migrations and Exposed tables for accounts,
      sessions, link tokens, tasks, occurrences, plan settings, moves,
      signals, applied actions and the change log. *(AC-3)*
- [ ] **T-3 API types** — DTOs, actions, change feed, mappers, JSON
      round trips. *(AC-12)*
- [ ] **T-4 Sign-in links and mail** — link request, tokens, rate limits,
      sign-up rule, `Mailer` and `SmtpMailer`. *(AC-5, AC-6, AC-9, AC-11)*
- [ ] **T-5 Accounts and sessions** — redeem link, create account, bearer
      and cookie sessions, sign out, `/api/me`, user scoping. *(AC-7, AC-8,
      AC-10, AC-13)*
- [ ] **T-6 Action endpoint** — ordering, idempotency, rejection reasons,
      task add, edit and delete. *(AC-14, AC-16, part of AC-15)*
- [ ] **T-7 Plan actions and re-planning** — the remaining AC-15 actions
      and running the planner after each batch, with the Anchored guard.
      *(AC-15, AC-17, AC-18)*
- [ ] **T-8 Change feed** — change log, cursor, snapshot, tombstones.
      *(AC-19)*
- [ ] **T-9 Push preview and move history** — *(AC-20, AC-21)*
- [ ] **T-10 Scheduled re-planning** — db-scheduler jobs for the grace
      period and end of day. *(AC-22)*
- [ ] **T-11 Private logs** — request log plugin, Logback rolling config,
      log and error tests. *(AC-23)*
- [ ] **T-12 Image and Compose** — Dockerfile, Compose file, `.env.example`,
      self-hosting notes. *(AC-24)*

T-4, T-5 and T-10 wait for the owner's answers to #44, #45 and #46 where
they depend on them.
