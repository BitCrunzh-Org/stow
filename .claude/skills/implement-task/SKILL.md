---
name: implement-task
description: Implementer procedure. Make the test-writer's tests for one task pass with the smallest design that meets the spec and CLAUDE.md rules. Used by the implementer agent.
---

# Implement a task

1. Read `CLAUDE.md`, the task, its ACs in `spec.md`, `plan.md`, and the tests
   the test-writer committed for this task.
2. Implement in the main source set (`src/commonMain/` unless the plan says
   otherwise) of the module the plan names,
   following the layout and dependency rules in CLAUDE.md.
3. Do not change tests. If a test is wrong or contradicts the spec, stop and
   report the conflict with the AC reference; do not work around it.
4. Run `./gradlew check` until green. Fix warnings you introduced.
5. Self-check against `REVIEW.md` blocking items before finishing.
6. Tick the task checkbox in `tasks.md`.
7. Commit with message `feat(T-n): <summary>` (or `fix`/`refactor`).
8. Report: files changed, ACs satisfied, open points.
