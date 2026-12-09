# 001 — Plan

## Workspace (AC-1)

- Root `package.json` (private), `pnpm-workspace.yaml` with `packages/*` and
  `apps/*`, `tsconfig.base.json` (strict, `noUncheckedIndexedAccess`,
  ES2023, NodeNext), ESLint flat config, Prettier.
- Root scripts: `lint`, `typecheck`, `test`, and `verify` = all three.
- Each package: `src/`, `test/`, `package.json` (`@stow/<name>`), `tsconfig.json`,
  Vitest. No build step needed yet; packages are consumed as TS source.

## Time representation

No `Date` inside the packages. The planner uses:

- `LocalDate` — `'YYYY-MM-DD'` string with helpers (`addDays`, `weekday`,
  `compare`, `daysBetween`) implemented on integer day numbers.
- `Minutes` — minutes since local midnight (0–1439).
- `Now` — `{ date: LocalDate, minutes: Minutes }`, always passed in.

Daylight-saving and time zones are handled by the apps when they convert to
instants (later slice), so the planner never sees a 23- or 25-hour day.

## `@stow/domain` (AC-2 … AC-6)

| Module | Contents | ACs |
| --- | --- | --- |
| `time.ts` | `LocalDate`, `Minutes`, `Now`, date helpers | all |
| `task.ts` | `Task` (all fields from *Tasks* "Task fields"), `TaskType`, `Priority`, `Energy` (1–3), `TimeMode`, `PreferredTime`, `IfNotDone`; `createTask(input)` applying `TYPE_DEFAULTS` | AC-2, AC-3 |
| `repeat.ts` | `RepeatRule` union; `occurrencesBetween(task, from, to)`; `nextOccurrenceAfter(task, date)` | AC-4 |
| `occurrence.ts` | `Occurrence` (`taskId`, `date`, `time?`, `status`, `moveCount`, `handPlaced`, `waitingSince?`, `notMoved?`), `OccurrenceStatus` | AC-5 |
| `capacity.ts` | `DayLimits` per weekday, `WakingHours` per weekday, `BusyBlock` (days, start, end, energy, restAfter, pauses) | AC-7, AC-8 |
| `settings.ts` | `UserSettings` and `DEFAULT_SETTINGS` | AC-6 |

## `@stow/planner` (AC-7 … AC-24)

Public API (one entry point, pure functions):

```ts
type PlanInput = { now: Now; tasks: Task[]; occurrences: Occurrence[];
                   limits: DayLimits; waking: WakingHours; busy: BusyBlock[];
                   settings: UserSettings };
type Move = { taskId; from: Slot; to: Slot | 'waiting' | 'cancelled';
              reason: 'automatic' | 'push' | 'by-hand' | { madeRoomFor: string };
              actor: 'planner' | 'user' | 'helper' };
type Signal = { kind: 'entered-waiting' | 'done-by-at-risk' | 'keeps-sliding'; taskId; date };
type PlanResult = { occurrences: Occurrence[]; moves: Move[]; signals: Signal[] };

replan(input): PlanResult                    // AC-11 … AC-19, AC-23
previewPushRestOfDay(input): PushPreview     // AC-20
pushRestOfDay(input): PlanResult             // AC-20
undoMoves(input, moves): PlanResult          // AC-20, AC-21
dayLoad(input, date): DayLoad                // AC-7, AC-8
```

| Module | Responsibility | ACs |
| --- | --- | --- |
| `load.ts` | energy, count, level per day | AC-7, AC-8 |
| `slots.ts` | `fits(…)`, `findSlot(…)` search order | AC-9, AC-10 |
| `due.ts` | which occurrences need re-planning at `now` | AC-11 … AC-14 |
| `order.ts` | comparator for placement order | AC-15 |
| `room.ts` | making room, one level deep | AC-16 |
| `waiting.ts` | waiting list, retry, Done by fallback | AC-17, AC-18 |
| `repeats.ts` | cancel near next repeat, no pile-ups | AC-19 |
| `push.ts` | preview, apply, same-day undo | AC-20 |
| `moves.ts` | move records, undo | AC-21 |
| `signals.ts` | signal rules | AC-23 |

## Test strategy

- Unit tests per module with Vitest, named after the AC.
- Planner tests build scenarios with a small fixture builder
  (`scenario().day('Tue').capacity(8, 6).task('Laundry', {energy: 2})…`) so a
  non-programmer can read them.
- AC-22: a static test scans `packages/domain/src` and `packages/planner/src`
  for forbidden calls; a property-style test runs `replan` twice on the same
  input and compares results.
- AC-24: one test file per worked example, with the spec's steps as comments.
- No manual verification in this slice.
