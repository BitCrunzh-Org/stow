# Stow — agent instructions

Stow (working name, formerly Huske) helps neurodivergent people and people with
PTSD get everyday and rare tasks done. It re-plans undone tasks automatically
from each day's energy and task capacity. V1 is a one-week trial prototype:
an iPhone app for the user and a web app for the helper.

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

## Roles

| Role | Definition | May change | Must not change |
| - | - | - | - |
| test-writer | `.claude/agents/test-writer.md` | `**/test/**`, `**/*.test.ts(x)`, test fixtures | `**/src/**`, specs |
| implementer | `.claude/agents/implementer.md` | `**/src/**`, package and build config, `tasks.md` checkboxes | tests (except compile fixes the test-writer agreed to), specs |
| reviewer | `.claude/agents/reviewer.md` + `REVIEW.md` | nothing (comments and review verdict only) | any file |

The test-writer always runs before the implementer for a task, in a separate
context, so tests are derived from the spec and not from the implementation.

## Hard gates

- **Trial gate:** no build is distributed to testers (TestFlight external
  testing, public helper URL) until the owner has used the app himself and
  recorded the result in `specs/trial-readiness.md`. Agents never fill in
  that file.
- **Privacy rules (design §8):** no private-task content to helpers, no task
  text in logs, emails, push payloads or third-party services, permissions
  enforced on the server, minimal account data. A PR that breaks one of these
  is rejected.
- **Anchored tasks never move** by the planner (tasks spec). No code path may
  move an Anchored task except the user unanchoring it.

## Architecture and decisions

- The current architecture is in `docs/architecture.md`; the decisions behind
  it are ADRs in `docs/adr/`. Read both before choosing a library, framework
  or pattern.
- Only use frameworks and libraries that an **Accepted** ADR or the library
  table in `docs/architecture.md` allows. Anything new, or a deviation, needs
  a new ADR (status Proposed) in a PR labelled `spec-change`.
- A PR that changes the architecture updates `docs/architecture.md` in the
  same PR.
- While ADRs 0002–0012 are Proposed, no implementation task starts.

## Architecture rules

- Layout:
  - `packages/domain` — task model, statuses, permissions and presets. Pure TS.
  - `packages/planner` — rule-based planner. Pure TS, depends only on `domain`.
  - `apps/api` — HTTP API, database, jobs, email, push nudges.
  - `apps/mobile` — iPhone user app.
  - `apps/helper-web` — helper web app.
- `domain` and `planner` do no I/O: no network, database, file system, logging,
  `Date.now()` or `Math.random()`. Time is passed in.
- The planner is deterministic and gives a reason for every move it makes.
- Apps depend on packages, never the other way round. Apps never import each other.
- Every helper request is checked against the permission model in
  `packages/domain` on the server, before any data is read.
- Data sent to a helper goes through one serializer that drops private-task
  content; never return a task row to a helper directly.
- User-facing text lives in translation files (Danish first), not in components.

## Commands

- Install: `pnpm install`
- Everything CI runs: `pnpm verify` (lint, type check, tests)
- Tests only: `pnpm test`
- One package: `pnpm --filter @stow/planner test`

## Pull requests

- Branch name: `task/NNN-T<n>-short-name`.
- Use the PR template. Keep PRs small (aim for under ~400 changed lines).
- Do not merge manually. Auto-merge happens when CI and the review gate pass.
