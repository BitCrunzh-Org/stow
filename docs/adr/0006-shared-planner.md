# ADR-0006: Shared, deterministic planner package; the server decides

**Status:** Proposed\
**Date:** 2026-12-09

## Context

Re-planning must happen even when the phone is off (tasks spec "When a task is
re-planned"). The user must be able to see why something moved. The phone
should still respond at once, also offline, for example to preview "Push the
rest of today".

## Decision

- The planner is a pure Kotlin module in common code (`shared/planner`) with no I/O,
  no clock reads and no randomness. The same input always gives the same
  output, and every move carries a reason.
- The server is the authority: it runs the planner and stores the result.
- The phone runs the same module to preview results and to keep the plan
  sensible while offline; the server's result replaces the preview on sync.

## Alternatives considered

- **Planner only on the phone:** fails when the phone is off, and helpers would
  see stale plans.
- **Planner only on the server:** the phone could not preview or act offline.
- **Constraint solver (OR-Tools CP-SAT, Timefold):** planned for later in the
  tasks spec; it would sit behind the same interface.

## Consequences

The planner can be tested thoroughly on its own, which is where most of the
risk is. Time zones and daylight saving are handled at the app boundary.
