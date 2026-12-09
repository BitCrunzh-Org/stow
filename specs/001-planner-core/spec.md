# 001 — Workspace skeleton, task model and planner core

**Design:** `specs/000-product/technical-design.md` §5, §10 phases 1–2; `docs/architecture.md`; ADR-0002, ADR-0006
**Depends on:** ADR-0002 to ADR-0006 being Accepted (PR 6)\
**Product spec:** `specs/000-product/spec-tasks-and-replanning.md` (cited below as *Tasks*)

## Goal

Set up the Gradle Kotlin Multiplatform build and the two pure modules
everything else depends on: `shared/domain` (the task model) and
`shared/planner` (the rule-based re-planner). When this slice is done, every re-planning rule in
the tasks spec runs and is tested without any app, server or database.

## In scope

- Gradle (Kotlin DSL, version catalog, wrapper), Kotlin 2.5 Multiplatform
  with JVM, Android, iOS and Wasm targets for the shared modules, kotlin.test,
  ktlint (Spotless) and detekt, `./gradlew check`, CI green.
- `shared/domain`: task fields and type defaults, occurrences and statuses,
  repeat rules, capacity, waking hours, busy time, user settings defaults.
- `shared/planner`: day load, slot finding, automatic re-planning, task order,
  making room, waiting list, cancel near next repeat, push the rest of the
  day, undo of a move, "keeps sliding" signal, signals for helper notes.

## Out of scope

- Apps (`api`, `mobile`, `helper-web`), database, sync, notifications: later slices.
- Delivering alerts or notes. The planner only returns *signals* that a later
  slice turns into alerts (helpers spec) or morning notes (views spec).
- Completion statistics, subtasks, helper permissions: later slices.
- Constraint solver (design §5, later).

## Privacy rules that apply (design §8)

- `domain` and `planner` do no I/O and no logging, so no task text can leak
  from them. AC-22 checks this.

## Acceptance criteria

Times are local wall-clock times in the user's time zone. The planner works on
local dates and minutes of the day; converting to and from real instants is a
later slice's job.

### Workspace

- **AC-1** `./gradlew check` (ktlint, detekt, all JVM, common and Wasm tests)
  passes on a clean checkout and in the CI `build` job, and both shared modules
  compile for the iOS targets on macOS. *(architecture: Repository layout)*

### Task model

- **AC-2** A task can be created from only a title and a date. Every other
  field takes the default from its type, as in the *Tasks* "Task fields" and
  "Task types" tables (for example Daily care: Anchored, energy 1, fixed time,
  daily; Household: can move, energy 2, open for the day). *(Tasks: Task fields, Task types)*
- **AC-3** A field set on a single task overrides its type default, for example
  a Household task made Anchored. *(Tasks: Task types)*
- **AC-4** Repeat rules expand to occurrences on the right dates for: none,
  daily, chosen weekdays, every N days, monthly and yearly. *(Tasks: Task fields)*
- **AC-5** Each occurrence has its own status (Planned, Done, Skipped, Moved,
  Cancelled, Waiting, Missed). Changing one occurrence never changes another
  occurrence of the same series. *(Tasks: Task status and repetition)*
- **AC-6** User settings default to: grace 60 min, waking hours 08:00–22:00
  every weekday, look-ahead 14 days, auto-move on, cancel near next repeat
  2 days, ask after 3 moves, late marking 7 days. *(Tasks: Decided questions)*

### Day load

- **AC-7** A day's load counts the energy and number of all planned
  occurrences on it, Anchored included, plus the energy (not the count) of
  busy time on that day. Paused busy time does not count. *(Tasks: Daily capacity, Busy time)*
- **AC-8** A day's level is *room left* when both energy and count are under
  80 % of their limits, *full* from 80 % up to and including 100 % of either,
  and *over* above either limit. Limits can differ per weekday. *(Tasks: Daily capacity)*

### Finding a slot

- **AC-9** A slot fits only if the day has room for the task's energy and for
  one more task, the time is inside waking hours, it does not overlap busy
  time, its rest after, another fixed-time task or that task's rest after, and
  it is not after the task's Done by date. *(Tasks: Finding a slot)*
- **AC-10** The search looks up to the look-ahead (default 14 days) for the
  nearest fitting slot in the task's preferred time of day, starting later
  today if that part of today has not passed; if none fits, the nearest
  fitting slot at any time. Preferred time "any" goes straight to the nearest
  fitting slot. A task open for the day is placed on a day, not at a time.
  *(Tasks: Finding a slot)* — **blocked by open question 1**

### When and what is re-planned

- **AC-11** A movable, Planned fixed-time occurrence is re-planned once its
  time plus the grace period has passed undone. A postponed reminder moves the
  start of the grace period to the last postponed time. *(Tasks: When a task is re-planned; Views: Postpone)*
- **AC-12** A movable, Planned open-for-the-day occurrence is re-planned when
  the day ends (end of waking hours). *(Tasks: When a task is re-planned)*
- **AC-13** An Anchored occurrence is never moved by the planner. When its day
  ends undone it becomes Missed and stays on its day. A missed Anchored
  occurrence is never added to a later day. *(Tasks: What is moved; repetition rule 3)*
- **AC-14** An occurrence whose task or user setting has auto-move off is not
  moved; it stays on its day and is marked "Not moved". *(Tasks: What is moved)*

### Order, making room and the waiting list

- **AC-15** When several occurrences need a slot they are placed one at a time
  in this order: priority (High, Normal, Low), nearest Done by date, most
  times moved, lower energy first, then planned order. *(Tasks: Which task goes first)*
- **AC-16** An occurrence that cannot otherwise be placed in time (it would
  miss its Done by date, or it is High and its nearest slot is more than
  2 days away) may move lower-priority, movable occurrences aside. It moves as
  few as possible, lowest priority and no Done by first; never hand-placed
  occurrences or occurrences on today. A moved-aside occurrence is placed
  again by the same rules but cannot move others in turn. *(Tasks: Making room)*
- **AC-17** An occurrence with no fitting slot in the look-ahead goes to the
  waiting list (status Waiting, with the time it started waiting). Waiting
  occurrences are tried again, in the AC-15 order, every time room appears
  (an occurrence done, skipped or cancelled; capacity raised; busy time
  paused). A repeating occurrence still waiting when its next repeat arrives
  is cancelled. *(Tasks: Waiting list)*
- **AC-18** An occurrence with a Done by date that still does not fit after
  making room is put on its Done by day even if that day becomes over.
  *(Tasks: Waiting list, last rule)*

### Repeats

- **AC-19** With cancel near next repeat on (N days), an occurrence whose only
  fitting slots are within N days of the series' next occurrence is Cancelled
  instead of moved. With it off, a moved occurrence is still dropped when the
  next occurrence arrives, so two never show at once. *(Tasks: Cancel near next repeat; repetition rules 1–2)*

### Push the rest of the day and undo

- **AC-20** "Push the rest of today" first returns a preview (which
  occurrences move, which stay). Applying it moves every Planned, movable
  occurrence left today, including those with auto-move off, by the
  re-planning rules starting tomorrow. Anchored occurrences stay. One undo
  restores all of them while it is still the same day. *(Tasks: Push the rest of the day)*
- **AC-21** Every move the planner makes is returned with its old day/time, new
  day/time, reason (automatic, push, by hand, made room for <task id>) and
  actor. Undoing an automatic move puts the occurrence back on its old day as
  Planned, or on today if that day has passed. *(Tasks: Undo and move history)*

### Signals and guarantees

- **AC-22** The planner is deterministic (same input, same output) and the
  `domain` and `planner` main source sets contain no I/O, logging,
  `Clock.System`, `Random`, or platform-specific (`actual`) code.
  *(design §5, §8; CLAUDE.md; ADR-0006)*
- **AC-23** The planner returns signals for later slices: *entered waiting
  list*, *Done by at risk* (AC-18), and *keeps sliding* the first time an
  occurrence reaches 3 moves (once per task). *(Tasks: Waiting list, Moved many times; Helpers: Alerts)*
- **AC-24** The planner's results for the three worked examples in the *Tasks*
  spec ("pushing a hard afternoon", "a task that keeps sliding", "priority and
  the waiting list") match the spec step by step. *(Tasks: Worked examples)* —
  **blocked by open questions 1 and 2**

## Open questions

These are not answered by the product spec. Each has a `spec-question` issue.
Tasks that depend on them wait for the owner's answer.

1. [#1](https://github.com/BitCrunzh-Org/stow/issues/1) **Time-of-day boundaries.** Where do morning, afternoon and evening start
   and end? The spec uses them for preferred time of day but does not define
   them. (Affects AC-10, AC-24.)
2. [#2](https://github.com/BitCrunzh-Org/stow/issues/2) **Slot granularity.** On what grid are fixed-time slots searched (for
   example every 15 minutes, or on the hour)? (Affects AC-10, AC-24.)
3. [#3](https://github.com/BitCrunzh-Org/stow/issues/3) **Monthly repeats on days that do not exist** (31st in a 30-day month,
   29 February yearly): last day of the month, or skip? (Affects AC-4.)
4. [#4](https://github.com/BitCrunzh-Org/stow/issues/4) **"Moved" vs "Planned" after a move.** The status table says a Moved
   occurrence "becomes Planned in the new slot". Should the move count and
   "moved" mark be kept on the occurrence (needed for AC-15 and the moved
   mark in the views spec) while its status is Planned? (Affects AC-5, AC-15.)
