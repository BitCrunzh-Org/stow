# 006 — Subtasks: plan

## Modules

| Module | What changes | ACs |
| - | - | - |
| `shared/domain` | `Subtask(id, title)`; `Task.subtasks: List<Subtask>`; validation (0–20, 1–80 chars) | AC-1 |
| `shared/api` | `SubtaskDto`; `ViewSettingsDto.subtaskProgress: Boolean = true` (last field); `TaskDto.subtasks` (last field, default empty); `OccurrenceDto.subtasksDone: List<String>` (last field, default empty); `Action.MarkSubtask` | AC-1–AC-5, AC-12 |
| `server` | migration: `subtasks(task_id, id, title, position)` and `subtask_done(account, task_id, repeat_date, subtask_id)`; `TaskStore`, `ActionService` (`MarkSubtask` with the permission check, list diff on edit), change log + history rows, feed; `view_settings` column for the progress switch (default on) | AC-2–AC-7, AC-3a, AC-12, AC-13 (logs) |
| `shared/client` | `Stow.sq` tables `subtask` and `subtask_done` (same shape as the server) for the list and marks; `LocalApply` for `MarkSubtask` and edits; `SubtaskProgress` (done / total per occurrence) | AC-4, AC-5, AC-9, AC-12 |
| `shared/ui` | `TaskFormSubtasks` (edit), `SubtaskList` (ticks; task sheet and Next), `SubtaskProgressBar` (Today, Week), "Er hele opgaven færdig?" dialog, settings switch | AC-8–AC-14 |

The progress switch is a field on `ViewSettingsDto` (app-wide, last field,
default on), so no new settings type is needed.

## Test strategy

- Unit: domain validation, list diff, progress, "last one ticked" rule.
- Server (MariaDB / Testcontainers): actions, refusals, migration from the
  previous version, feed, history, no subtask text in logs.
- Client: store round trip, `LocalApply`, offline queue.
- Compose UI (jvmTest): edit section, task sheet and Next ticks, no
  bar in Next, the question, the bar on/off in Today and Week,
  screen-reader labels.
- Manual: on a phone, tick through a task's steps (walk-through).
