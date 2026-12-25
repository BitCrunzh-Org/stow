# 001 — Tasks

Each task is one PR. Test-writer first, then implementer.

- [x] **T-1 Build skeleton** — Gradle wrapper, version catalog, Kotlin
      Multiplatform convention plugin, Spotless/ktlint, detekt, empty
      `shared/domain` and `shared/planner` modules with one trivial test each.
      *(AC-1)*
- [x] **T-2 Time and task model** — `Time.kt`, `Task.kt`, `Settings.kt`,
      type defaults. *(AC-2, AC-3, AC-6)*
- [x] **T-3 Repeats and occurrences** — repeat expansion and occurrence
      statuses, including last day of month and the move count.
      *(AC-4, AC-5)*
- [x] **T-4 Capacity and day load** — limits, waking hours, busy time, load
      levels. *(AC-7, AC-8)*
- [x] **T-5 Finding a slot** — fit rules, 30-minute grid and search order.
      *(AC-9, AC-10)*
- [x] **T-6 Due for re-planning** — fixed-time grace, end of day, Anchored to
      Missed, auto-move off. *(AC-11, AC-12, AC-13, AC-14)*
- [x] **T-7 Order and making room** — placement order and one-level making
      room. *(AC-15, AC-16)*
- [x] **T-8 Waiting list and Done by fallback** — *(AC-17, AC-18)*
- [x] **T-9 Repeats in re-planning** — cancel near next repeat, no pile-ups.
      *(AC-19)*
- [x] **T-10 Push the rest of the day, moves and undo** — *(AC-20, AC-21)*
- [x] **T-11 Signals and purity checks** — *(AC-22, AC-23)*
- [x] **T-12 Worked examples** — the three *Tasks* worked examples as
      end-to-end planner tests. *(AC-24)*
- [x] **T-13 Owner answers in the model and slot search** — fixed time with
      no time is open for the day, a time outside the times of day takes the
      nearest time of day (#11, #12); on a later day keep the original time if
      free, never the rest of the same time of day, and keep the task's own
      rest after free (#17, #18, #19). Do this before T-12. *(AC-2, AC-9, AC-10)*
- [x] **T-14 Expired tasks** — Expired status, Done by passed goes to the
      expired list instead of the waiting list (replaces the T-8 behaviour),
      and the expired signal (#24). *(AC-5, AC-18a, AC-23)*
- [x] **T-15 Push moves name who pushed** — a push's moves carry the
      actor who asked for it (user, or a helper with permission) instead of
      the planner, through to the server's move history and the change
      feed. *(AC-21; #26 answer 5)*

Open questions are tracked as `spec-question` issues; a task that depends on
one waits for its answer.
