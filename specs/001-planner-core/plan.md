# 001 — Plan

## Build (AC-1)

- Gradle with Kotlin DSL, `gradle/libs.versions.toml`, wrapper committed,
  JDK 21.
- A convention plugin in `build-logic/` applies Kotlin Multiplatform with the
  targets `jvm`, `androidTarget`, `iosArm64`, `iosSimulatorArm64` and
  `wasmJs`, plus Spotless (ktlint) and detekt.
- Modules: `:shared:domain`, `:shared:planner` (depends on `domain`).
- Dependencies allowed in these modules: Kotlin stdlib, kotlinx-datetime,
  kotlinx-serialization. Tests: kotlin.test, Kotest assertions.
- `./gradlew check` runs everything CI runs on Linux. iOS compilation is
  checked on macOS (a CI job added in a later slice).

## Time representation

The planner never reads the clock. It uses kotlinx-datetime value types:

- `LocalDate` for days, `LocalTime` (minute precision) for times of day.
- `Now(date: LocalDate, time: LocalTime)`, always passed in.

Daylight saving and time zones are handled by the apps when they convert to
instants (later slice), so the planner never sees a 23- or 25-hour day.

## `shared/domain` (AC-2 … AC-6)

Package `app.stow.domain`.

| File | Contents | ACs |
| --- | --- | --- |
| `Time.kt` | `Now`, date helpers (weekday, days between) | all |
| `Task.kt` | `Task` (all fields from *Tasks* "Task fields"), enums `TaskType`, `Priority`, `TimeMode`, `PreferredTime`, `IfNotDone`; `Energy` (1–3, value class); `Task.create(...)` applying `TypeDefaults` | AC-2, AC-3 |
| `Repeat.kt` | sealed `RepeatRule` (incl. `MonthlyOnDay`, `MonthlyLastDay`; day 29–31 clamps to month end); `occurrencesBetween(task, from, to)`; `nextOccurrenceAfter(task, date)` | AC-4 |
| `Occurrence.kt` | `Occurrence` (`taskId`, `date`, `time`, `status`, `moveCount`, `handPlaced`, `waitingSince`, `notMoved`), enum `OccurrenceStatus` | AC-5 |
| `Capacity.kt` | `DayLimits` per weekday, `WakingHours` per weekday, `BusyBlock` (days, start, end, energy, restAfter, pauses) | AC-7, AC-8 |
| `Settings.kt` | `UserSettings` and `UserSettings.DEFAULT`, incl. `TimesOfDay` boundaries; `SLOT_GRID_MINUTES = 30` | AC-6 |

## `shared/planner` (AC-7 … AC-24)

Package `app.stow.planner`. Public API (one object, pure functions):

```kotlin
data class PlanInput(val now: Now, val tasks: List<Task>, val occurrences: List<Occurrence>,
                     val limits: DayLimits, val waking: WakingHours,
                     val busy: List<BusyBlock>, val settings: UserSettings)
data class Move(val taskId: TaskId, val from: Slot, val to: MoveTarget,   // Slot, Waiting or Cancelled
                val reason: MoveReason, val actor: Actor)                // Automatic, Push, ByHand, MadeRoomFor(id)
data class Signal(val kind: SignalKind, val taskId: TaskId, val date: LocalDate)
data class PlanResult(val occurrences: List<Occurrence>, val moves: List<Move>, val signals: List<Signal>)

object Planner {
    fun replan(input: PlanInput): PlanResult                      // AC-11 … AC-19, AC-23
    fun previewPushRestOfDay(input: PlanInput): PushPreview       // AC-20
    fun pushRestOfDay(input: PlanInput): PlanResult               // AC-20
    fun undoMoves(input: PlanInput, moves: List<Move>): PlanResult // AC-20, AC-21
    fun dayLoad(input: PlanInput, date: LocalDate): DayLoad       // AC-7, AC-8
}
```

| Module | Responsibility | ACs |
| --- | --- | --- |
| `Load.kt` | energy, count, level per day | AC-7, AC-8 |
| `Slots.kt` | `fits(…)`, `findSlot(…)` search order | AC-9, AC-10 |
| `Due.kt` | which occurrences need re-planning at `now` | AC-11 … AC-14 |
| `Order.kt` | `Comparator` for placement order | AC-15 |
| `Room.kt` | making room, one level deep | AC-16 |
| `Waiting.kt` | waiting list, retry, Done by fallback | AC-17, AC-18 |
| `Repeats.kt` | cancel near next repeat, no pile-ups | AC-19 |
| `Push.kt` | preview, apply, same-day undo | AC-20 |
| `Moves.kt` | move records, undo | AC-21 |
| `Signals.kt` | signal rules | AC-23 |

## Test strategy

- Unit tests in `commonTest` with kotlin.test, run on JVM and Wasm, named
  after the AC (backtick names).
- Planner tests build scenarios with a small fixture builder
  (`scenario { day(TUESDAY) { capacity(8, 6) }; task("Laundry") { energy = 2 } }`) so a
  non-programmer can read them.
- AC-22: a JVM test scans `shared/domain/src/commonMain` and
  `shared/planner/src/commonMain` for forbidden calls; a property-style test runs `replan` twice on the same
  input and compares results.
- AC-24: one test file per worked example, with the spec's steps as comments.
- No manual verification in this slice.
