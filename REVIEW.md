# Review standard

Used by the reviewer agent (`.claude/skills/review-pr`) and by humans.
The reviewer approves only when there are no **blocking** findings.

## Blocking (request changes)

1. **Spec conformance** — the change does something the linked spec/task does
   not ask for, or misses an acceptance criterion it claims to cover.
2. **Traceability** — the PR does not list task IDs and acceptance criteria,
   or tests do not reference the AC they verify.
3. **Privacy** (design §8) — private-task content reachable by a helper; task
   text in logs, emails, push payloads, error reports or third-party calls;
   new personal data collected; a new external service; secrets in the repo.
4. **Permissions** (helpers spec) — a helper action not checked on the server,
   a check done only in the UI, a helper able to change permissions, or a
   default that differs from the spec (for example helper pushing the day).
5. **Planner rules** (tasks spec) — an Anchored task moved, a hand-placed or
   today's task moved aside, a move without a stored reason, non-deterministic
   output, or a default that differs from the decided questions.
6. **Architecture** — I/O, logging, clock reads or randomness in `domain` or
   `planner`; packages importing apps; apps importing each other; UI text
   hard-coded instead of in translation files.
7. **Tests** — new behaviour without tests, tests weakened or deleted to make
   the build pass, tests that only assert mocks were called, flaky timing.
8. **Correctness bugs** — logic errors, time zone and daylight-saving mistakes,
   race conditions, unhandled failures, data loss on sync.

## Non-blocking (comment as `nit:`)

Naming, small readability improvements, documentation wording, optional
refactors. Nits never block approval.

## Format

- One inline comment per finding, on the relevant line.
- Start each comment with `blocking:` or `nit:`.
- Blocking comments state what is wrong, why (cite spec section / rule), and
  what a fix looks like.
- End with a summary review: verdict, list of blocking findings, and which
  acceptance criteria are verified by tests.
