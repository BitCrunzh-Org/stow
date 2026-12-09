# ADR-0007: Own offline sync: action queue up, change feed down

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Reminders and Done must work without network (views spec "Without network").
A user has about 50 to 150 tasks in the 14-day window (tasks spec), so the data
per user is small. The server checks permissions and re-plans, so it must see
every change as a meaningful action, not as raw row edits.

## Decision

- The phone keeps the user's tasks, occurrences and settings in SQLite through
  SQLDelight. The sync engine lives in `shared/client` and is common Kotlin.
- Every change is an action ("done", "postpone", "add task"…) stored in a
  local queue with a client id and sent in order when online. The server
  applies each action once (idempotent by id).
- The server keeps a change sequence per user. Clients pull everything changed
  since their last cursor, after sending actions and when a push nudge arrives.
- Conflicts: the server's order of actions wins. An action that no longer
  applies (for example Done on a task a helper deleted) is reported back and
  shown to the user in plain words.

## Alternatives considered

- **PowerSync (Postgres to SQLite sync engine):** strong fit and self-hostable
  (Open Edition, Functional Source License), but its Kotlin Multiplatform SDK
  is still Alpha. Not chosen for V1 because it adds a service to run and self-host,
  and our data is small. It is the first option if our own sync grows complex.
- **ElectricSQL and similar:** same trade-off.
- **Online only:** breaks the offline requirement.

## Consequences

A few hundred lines of common Kotlin that we own and test once for all
clients. The web app uses the same engine with an in-memory store.
