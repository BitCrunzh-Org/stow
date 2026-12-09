---
name: spec-slice
description: Turn a phase or feature of the product spec into specs/NNN-name/spec.md, plan.md and tasks.md with numbered acceptance criteria and tasks. Use when starting a new phase or feature, never for a single task.
---

# Spec slice

Input: a phase/feature name from `specs/000-product/technical-design.md`.

1. **Check the order.** Slices follow the build phases in
   `specs/000-product/technical-design.md` §10. A slice for testers
   (distribution) needs the trial gate in §10 to be passed by the owner.
2. **Pick the number.** Next free `NNN` under `specs/`.
3. **Write `spec.md`** — goal, in/out of scope, and acceptance criteria
   `AC-1..n`. Each AC is observable and testable (or explicitly marked
   *manual*), cites the design section it comes from, and states behaviour,
   not implementation. Each AC cites the product spec section it comes from (for example
   `spec-tasks-and-replanning.md` "Finding a slot"). Copy the privacy rules
   from design §8 that apply.
4. **Write `plan.md`** — packages, modules and types per CLAUDE.md layout, which AC each
   type serves, and the test strategy (unit, API integration, screen, or manual on a phone).
5. **Write `tasks.md`** — ordered tasks `T-1..n`, each small enough for one
   PR, each listing the ACs it covers. Every AC is covered by at least one task.
6. **Open questions.** Anything the design leaves open (see design §11) goes
   into a `## Open questions` section and a GitHub issue labelled
   `spec-question`. Do not invent answers.
7. Open the result as a PR labelled `spec-change`. It is reviewed by the owner
   and is never auto-merged.
