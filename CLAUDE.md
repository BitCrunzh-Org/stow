# Stow — agent instructions

Stow (working name, formerly Huske) helps neurodivergent people and people with
PTSD get everyday and rare tasks done. It re-plans undone tasks automatically
from each day's energy and task capacity. V1 is a one-week trial prototype:
an Android app for the user and a web app for the helper (iPhone postponed,
ADR-0017; the shared code keeps its iOS targets).

The source of truth is `specs/000-product/`: the technical design
(`technical-design.md`) and the three reviewed product specs it links to.

## Spec-driven development

All work follows this chain. Nothing is built that does not trace back to the spec.

```
specs/000-product/*.md                  (product + technical design, owned by the human)
  -> specs/NNN-feature/spec.md          (feature slice: scope + acceptance criteria AC-n)
  -> specs/NNN-feature/plan.md          (technical approach, modules, interfaces)
  -> specs/NNN-feature/tasks.md         (small tasks T-n, each mapped to AC-n)
  -> tests (test-writer)  -> code (implementer)  -> PR -> review (reviewer) -> auto-merge
```

- One task (or a tightly related group) per pull request.
- Every PR description lists the task IDs and acceptance criteria it covers.
- If the spec is wrong, ambiguous or missing something, do not guess. Open a
  GitHub issue labelled `spec-question` and stop work on that task.
- Spec changes are made by the human only. Agents may propose them in a PR
  labelled `spec-change`, which is never auto-merged.
- `.github/CODEOWNERS` requests the owner's review on every PR that touches
  `specs/`, `docs/adr/`, `docs/architecture.md`, `.github/` or this file.

## Roles

| Role | Definition | May change | Must not change |
| - | - | - | - |
| test-writer | `.claude/agents/test-writer.md` | test source sets (`**/src/*Test/**`), test fixtures | main source sets (`**/src/*Main/**`), specs |
| implementer | `.claude/agents/implementer.md` | main source sets (`**/src/*Main/**`), Gradle build files, `tasks.md` checkboxes | tests (except compile fixes the test-writer agreed to), specs |
| reviewer | `.claude/agents/reviewer.md` + `REVIEW.md` | nothing (comments and review verdict only) | any file |

The test-writer always runs before the implementer for a task, in a separate
context, so tests are derived from the spec and not from the implementation.

## Hard gates

- **Trial gate:** no build is distributed to testers (TestFlight external
  testing, Android APK download link, public helper URL) until the owner has
  used the app himself and recorded the result in `specs/trial-readiness.md`.
  Agents never fill in that file.
- **Privacy rules (design §8):** no private-task content to helpers, no task
  text in logs, emails, push payloads or third-party services, permissions
  enforced on the server, minimal account data. A PR that breaks one of these
  is rejected.
- **Anchored tasks never move** by the planner (tasks spec). No code path may
  move an Anchored task except the user unanchoring it. Editing the task's own
  day or time in its form is not a move: the user may do it, and so may a
  helper with permission to edit that task (owner, 2026-12-23, #161).

## Architecture and decisions

- The current architecture is in `docs/architecture.md`; the decisions behind
  it are ADRs in `docs/adr/`. Read both before choosing a library, framework
  or pattern.
- Only use frameworks and libraries that an **Accepted** ADR or the library
  table in `docs/architecture.md` allows. Anything new, or a deviation, needs
  a new ADR (status Proposed) in a PR labelled `spec-change`.
- A PR that changes the architecture updates `docs/architecture.md` in the
  same PR.
- ADRs 0002–0012 were accepted by the owner on 2026-12-09 (PR #6); implementation may start, one task per PR.
- ADR-0013 (Android app in the first trial) was accepted by the owner on 2026-12-11.
- ADR-0014 (test-only JVM targets, Android build switch) was accepted by the owner on 2026-12-12.
- ADR-0015 (periodic background sync now, push later) was accepted by the owner on 2026-12-23.

## Architecture rules

- Layout: see `docs/architecture.md` ("Repository layout").
- `shared/domain` and `shared/planner` are common Kotlin and do no I/O: no
  network, database, file system, logging, `Clock.System`, or `Random`.
  Time is passed in.
- Only `server` may import JDBC, Exposed or Ktor server; only `actual`
  implementations may call platform APIs.
- The planner is deterministic and gives a reason for every move it makes.
- Apps and `server` depend on `shared/*`, never the other way round.
- Every helper request is checked against the permission model in
  `shared/domain` on the server, before any data is read.
- Data sent to a helper goes through one serializer that drops private-task
  content; never return a task row to a helper directly.
- User-facing text lives in Compose resources (Danish first), not in code.

## Commands

- Everything CI runs: `./gradlew check` (lint, detekt, all JVM/common/Wasm tests)
- One module: `./gradlew :shared:planner:allTests`
- iOS tests (macOS only): `./gradlew iosSimulatorArm64Test`

## Pull requests

- Branch name: `task/NNN-T<n>-short-name`.
- Use the PR template. Keep PRs small (aim for under ~400 changed lines).
- Do not merge manually. Auto-merge happens when CI and the review gate pass.
