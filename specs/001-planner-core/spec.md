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
  daily; Household: can move, energy 2, open for the day). A fixed-time task
  with no time is treated as open for the day until a time is added. A task
  with a fixed time prefers the time of day that time falls in; a time outside
  morning, afternoon and evening takes the nearest one (07:30 is morning, 22:30
  is evening). *(Tasks: Task fields, Task types; owner answers to
  [#11](https://github.com/BitCrunzh-Org/stow/issues/11) and
  [#12](https://github.com/BitCrunzh-Org/stow/issues/12))*
- **AC-3** A field set on a single task overrides its type default, for example
  a Household task made Anchored. *(Tasks: Task types)*
- **AC-4** Repeat rules expand to occurrences on the right dates for: none,
  daily, chosen weekdays, every N days, monthly on a day number, monthly on
  the last day of the month, and yearly. A monthly repeat on day 29, 30 or 31
  falls on the last day of any month that is shorter, in that same month; a
  yearly repeat on 29 February falls on 28 February in other years. No
  occurrence is skipped or moved into the next month. *(Tasks: Task fields;
  owner answer to [#3](https://github.com/BitCrunzh-Org/stow/issues/3))*
- **AC-5** Each occurrence has its own status (Planned, Done, Skipped, Moved,
  Cancelled, Waiting, Missed, Expired). Changing one occurrence never changes another
  occurrence of the same series. When the planner moves an occurrence, its
  status is Planned in the new slot and it keeps a move count and a moved
  flag, which placement order (AC-15), the question after 3 moves and the
  moved mark use. *(Tasks: Task status and repetition; owner answer to
  [#4](https://github.com/BitCrunzh-Org/stow/issues/4))*
- **AC-6** User settings default to: missed tasks re-planned at the end of the
  day except those with Done by today (AC-11), grace 30 min, waking hours 08:00–22:00
  every weekday, look-ahead 14 days, auto-move on, cancel near next repeat
  2 days, ask after 3 moves, late marking 7 days, and times of day morning
  08:00–12:00, afternoon 12:00–17:00, evening 17:00–22:00 (start included,
  end excluded), which the user can adjust. *(Tasks: Decided questions; owner
  answer to [#1](https://github.com/BitCrunzh-Org/stow/issues/1))*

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
  it is not after the task's Done by date. The task's own rest after must also
  be free: the slot plus its rest after may not overlap busy time or another
  fixed-time task. *(Tasks: Finding a slot; owner answer to
  [#19](https://github.com/BitCrunzh-Org/stow/issues/19))*
- **AC-10** The search looks up to the look-ahead (default 14 days) for the
  nearest fitting slot in the task's preferred time of day (for a time outside
  the times of day, the nearest time of day, see AC-2), starting later today if
  that part of today has not passed; if none fits, the nearest fitting slot at
  any time. Preferred time "any" goes straight to the nearest fitting slot. A
  task open for the day is placed on a day, not at a time. New start times for
  a fixed-time task are on a 30-minute grid (:00 or :30).
  A fixed-time occurrence that is re-planned because its time passed moves to
  that time of day on a later day, with one exception: when AC-11 re-plans it
  the same day, it first takes the nearest fitting slot later today, in the
  same time of day if that has one, else at any time. If nothing fits later
  today, one with Done by today stays where it is until the day ends, which
  does not count as a move. Any other goes to a later day by the
  rule above. On the day it moves to, it keeps its
  original time if that time fits, otherwise it takes the nearest fitting
  grid time in the same time of day.
  *(Tasks: Finding a slot; owner answers to
  [#1](https://github.com/BitCrunzh-Org/stow/issues/1),
  [#2](https://github.com/BitCrunzh-Org/stow/issues/2),
  [#12](https://github.com/BitCrunzh-Org/stow/issues/12),
  [#17](https://github.com/BitCrunzh-Org/stow/issues/17),
  [#18](https://github.com/BitCrunzh-Org/stow/issues/18) and
  [#39](https://github.com/BitCrunzh-Org/stow/issues/39), changed by the owner
  2026-12-25)*

### When and what is re-planned

- **AC-11** When a movable, Planned fixed-time occurrence is re-planned follows
  the user's setting for missed tasks. *(Tasks: When a task is re-planned;
  Views: Postpone; owner 2026-12-25)*
  - **End of day:** when its day ends undone, as in AC-12. During the
    day the planner neither moves it nor counts it as passed.
  - **End of day, except Done by today** (default): as End of day, but an
    occurrence whose Done by date is today follows The same day.
  - **The same day:** once the grace period has passed after its time and
    duration. A postponed reminder moves its time to the last postponed time
    for this.
  - An occurrence whose own time and duration are not over when the day ends is
    not passed before they are.
  - With all three, the slot and the energy keep counting on the day until then.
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
- **AC-18a** A movable occurrence that is not done when its Done by day has
  ended (Planned or Waiting) becomes Expired: it leaves the plan and the
  waiting list, is never placed again by the planner, and the change is
  returned as a move with its own reason. An Anchored occurrence still becomes
  Missed (AC-13). Re-planning an expired occurrence by hand, and notifications
  or summaries of expired tasks, belong to later slices. *(Tasks: Expired
  tasks; owner answer to [#24](https://github.com/BitCrunzh-Org/stow/issues/24))*

### Repeats

- **AC-19** With cancel near next repeat on (N days), an occurrence whose only
  fitting slots are within N days of the series' next occurrence (N days or
  fewer before it, counted back from the next occurrence) is Cancelled
  instead of moved. With it off, a moved occurrence is still dropped when the
  next occurrence arrives, so two never show at once. A task's N follows the
  user setting unless that task overrides it. A time later the same day
  (AC-10) is always allowed, however near the next occurrence is; only a move
  to another day can be cancelled here. *(Tasks: Cancel near next repeat;
  repetition rules 1–2; owner answers to [#13](https://github.com/BitCrunzh-Org/stow/issues/13) and
  [#25](https://github.com/BitCrunzh-Org/stow/issues/25))*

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
  list*, *Done by at risk* (AC-18), *expired* (AC-18a), and *keeps sliding* the first time an
  occurrence reaches 3 moves (once per task). *(Tasks: Waiting list, Moved many times; Helpers: Alerts)*
- **AC-24** The planner's results for the three worked examples in the *Tasks*
  spec ("pushing a hard afternoon", "a task that keeps sliding", "priority and
  the waiting list") match the spec step by step, with "The same day" where the
  example says so. *(Tasks: Worked examples)*

## Answered questions

The owner answered these on 2026-12-09 and 2026-12-10; the answers are in the
ACs above.

1. [#1](https://github.com/BitCrunzh-Org/stow/issues/1) Times of day: morning 08:00–12:00, afternoon 12:00–17:00,
   evening 17:00–22:00, adjustable by the user. (AC-6, AC-10)
2. [#2](https://github.com/BitCrunzh-Org/stow/issues/2) Slot grid: 30 minutes. (AC-10)
3. [#3](https://github.com/BitCrunzh-Org/stow/issues/3) Month end: "last day of the month" is its own repeat option; day
   29–31 falls on the last day of shorter months, and the task editor warns
   about this when the user picks day 29 or later (that warning belongs to the
   task editor slice, not this one). (AC-4)
4. [#4](https://github.com/BitCrunzh-Org/stow/issues/4) Move count: kept, with a moved flag, while the status is
   Planned. (AC-5)
5. [#11](https://github.com/BitCrunzh-Org/stow/issues/11) Fixed time with no time: treated as open for the day. (AC-2)
6. [#12](https://github.com/BitCrunzh-Org/stow/issues/12) Time outside the times of day: nearest time of day. (AC-2, AC-10)
7. [#13](https://github.com/BitCrunzh-Org/stow/issues/13) Cancel near next repeat: a task follows the user setting
   unless overridden. (AC-19)
8. [#17](https://github.com/BitCrunzh-Org/stow/issues/17) Time on the later day: the original time if it is free,
   otherwise the nearest free time in the same time of day. (AC-10)
9. [#18](https://github.com/BitCrunzh-Org/stow/issues/18) A task missed in a time of day is not moved into the rest
   of that time of day; it moves to that time of day on a later day. (AC-10)
10. [#19](https://github.com/BitCrunzh-Org/stow/issues/19) A moved task's own rest after must be free too. (AC-9)
11. [#24](https://github.com/BitCrunzh-Org/stow/issues/24) A task past its Done by date is expired: it goes to a
    list of expired tasks and is only re-planned by hand. Notifications and
    summaries of expired tasks, which can depend on priority, come in later
    slices. (AC-5, AC-18a, AC-23)
12. The expired list (a view in a later slice) holds Expired and Cancelled
    occurrences, not Missed ones, and can be filtered by type, priority, reason
    and date. The planner already returns both statuses with their move
    reasons, so this slice needs no change. (Owner decision, 2026-12-10)
13. [#39](https://github.com/BitCrunzh-Org/stow/issues/39) A missed occurrence is never placed later the same day,
    not even by the any-time fallback; only later days. (AC-10) Changed by the
    owner 2026-12-25: a task that is re-planned the same day (AC-11) gets a
    time later today if one fits.
14. [#26](https://github.com/BitCrunzh-Org/stow/issues/26) Push the rest of the day and undo (owner, 2026-12-23, one
    card per point). (AC-20, AC-21)
    1. A pushed task whose Done by is today goes to the waiting list.
    2. Undo when the old day has passed puts the task on today at its old
       time.
    3. An undo does nothing if the task has since been done or moved again.
    4. An undo stays in the history as an undone move, and the task's move
       count goes down by one.
    5. **A push move is recorded with the person who pushed (the user, or a
       helper with permission) as actor, not the planner.** This changes
       what was built (task T-15).
    6. A push can be undone for the rest of the same day; after that, single
       moves can still be undone from the history.
    7. "That day has passed" means a date before today (after midnight), not
       the end of waking hours.
    8. A push may move lower-priority tasks aside on later days, the same way
       re-planning makes room; Anchored tasks never move.
