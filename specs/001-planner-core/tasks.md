# 001 — Tasks

Each task is one PR. Test-writer first, then implementer.

- [ ] **T-1 Build skeleton** — Gradle wrapper, version catalog, Kotlin
      Multiplatform convention plugin, Spotless/ktlint, detekt, empty
      `shared/domain` and `shared/planner` modules with one trivial test each.
      *(AC-1)*
- [ ] **T-2 Time and task model** — `Time.kt`, `Task.kt`, `Settings.kt`,
      type defaults. *(AC-2, AC-3, AC-6)*
- [ ] **T-3 Repeats and occurrences** — repeat expansion and occurrence
      statuses. Waits for open question 3 ([#3](https://github.com/BitCrunzh-Org/stow/issues/3)) for month-end rules
      and question 4 ([#4](https://github.com/BitCrunzh-Org/stow/issues/4)) for the move count. *(AC-4, AC-5)*
- [ ] **T-4 Capacity and day load** — limits, waking hours, busy time, load
      levels. *(AC-7, AC-8)*
- [ ] **T-5 Finding a slot** — fit rules and search order. Waits for open
      questions 1 and 2 ([#1](https://github.com/BitCrunzh-Org/stow/issues/1), [#2](https://github.com/BitCrunzh-Org/stow/issues/2)). *(AC-9, AC-10)*
- [ ] **T-6 Due for re-planning** — fixed-time grace, end of day, Anchored to
      Missed, auto-move off. *(AC-11, AC-12, AC-13, AC-14)*
- [ ] **T-7 Order and making room** — placement order and one-level making
      room. *(AC-15, AC-16)*
- [ ] **T-8 Waiting list and Done by fallback** — *(AC-17, AC-18)*
- [ ] **T-9 Repeats in re-planning** — cancel near next repeat, no pile-ups.
      *(AC-19)*
- [ ] **T-10 Push the rest of the day, moves and undo** — *(AC-20, AC-21)*
- [ ] **T-11 Signals and purity checks** — *(AC-22, AC-23)*
- [ ] **T-12 Worked examples** — the three *Tasks* worked examples as
      end-to-end planner tests. *(AC-24)*

Tasks T-1, T-2, T-4 and T-6 do not depend on the open questions and can start
as soon as this slice is merged.
