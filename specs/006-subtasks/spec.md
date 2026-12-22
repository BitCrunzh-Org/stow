# 006 — Subtasks

**Design:** `specs/000-product/technical-design.md` §2 (Tasks row: subtasks
are in the trial build), §5, §8; `docs/architecture.md` ("How data flows");
ADR-0007 (sync)\
**Depends on:** slice 002 (server), slice 003 (user app), slice 004 T-8
(notification answers, for "subtasks never ring")\
**Product specs:** `spec-tasks-and-replanning.md` (*Tasks*: "Subtasks",
"Task fields", "History"), `spec-views-and-reminders.md` (*Views*: "Next
task", "Today view", "Task actions")\
**Requested by:** the owner on 2026-12-22 (card: "Yes, spec subtasks now").

## Goal

A task can be broken down into small steps. The user ticks the steps off
one by one, sees how far they are, and is asked whether the whole task is
done when the last step is ticked. Steps never get times or reminders of
their own and follow the task when it moves.

## In scope

- `shared/domain`, `shared/api`: the subtask list on a task and the done
  marks per occurrence.
- `server`: storing subtasks and done marks (one Flyway migration, number
  taken at build time, see the helper slice note below), the actions, the
  change feed, the history entries.
- `shared/client`: store, sync and `LocalApply` for subtasks; progress.
- `shared/ui`: editing subtasks in the add and edit sheet, ticking them in
  the task sheet and in Next, a progress bar in Today and Week, the "whole task done?" question, the progress setting. Danish
  text.

## Out of scope

- Helpers adding, editing or removing subtasks: the helper web app slice
  (005), which reuses the actions defined here.
- Reminders, times or days per subtask (never, *Tasks* "No own timing").
- Subtasks on busy time.
- Reordering by drag; a subtask can be removed and added again.

## Privacy rules that apply (design §8)

1. Subtask titles are task content: never in logs, notifications, emails
   or push payloads.
2. A private task's subtasks are as private as its title. Helpers never
   get them (the helper serializer in slice 005 drops them).
3. Permissions are checked on the server before anything is read or
   written.

## Acceptance criteria

### Data and server

- **AC-1** A task has an ordered list of 0 to 20 subtasks. Each has a
  stable id and a title of 1 to 80 characters (trimmed). The list belongs
  to the task (all its occurrences). *(Tasks "Subtasks"; proposed default:
  the limits)*
- **AC-2** `AddTask` and `EditTask` carry the list. An edit that drops a
  subtask removes it and its done marks; an edit that renames one keeps
  its marks. A list over 20 or a bad title is refused with 400
  `invalid_actions` and nothing in the batch is applied.
- **AC-3** A new action `MarkSubtask(taskId, repeatDate, subtaskId, done)`
  sets or clears one subtask's done mark for one occurrence. It never
  marks the main task (*Tasks* "Main task is marked separately"). Marking
  an unknown subtask, a deleted task or an occurrence that is not Planned
  (or within the late-marking limit for Missed) is refused as
  `NOT_APPLICABLE`.
- **AC-3a** Who may tick: the server checks every `MarkSubtask` against
  the permission model in `shared/domain` before it reads any data. The
  user may always tick their own subtasks. A helper may tick only where
  their permissions let them mark the main task done (slice 005); without
  that permission, and always on a private task, the request is refused
  as forbidden and nothing about the task is read or returned. Adding,
  editing and removing subtasks follow the same permission as editing the
  task. *(Tasks "Subtasks": user and helper can edit; design §8
  "permissions enforced on the server"; proposed default: ticking follows
  marking done)*
- **AC-4** Done marks are kept per occurrence (task + repeat date). The
  next repeat of a repeating task starts with every subtask unticked. A
  moved occurrence keeps its marks, because its key does not change.
  *(Tasks "No own timing"; proposed default: marks per occurrence)*
- **AC-5** The change feed carries the subtask list with the task and the
  done marks with the occurrence. Old rows read as an empty list and no
  marks.
- **AC-6** Every subtask change (added, renamed, removed, ticked,
  unticked) is a history entry with who made it (user or helper). The
  task sheet's history shows it; the task's own view does not say who
  added a subtask. *(Tasks "History")*
- **AC-7** The planner ignores subtasks: they change no energy, duration,
  slot or move.

### Phone

- **AC-8** Under "More", the add and edit sheet has a "Delopgaver" section:
  a list of the subtasks with a remove button each and an "Tilføj
  delopgave" field. It is also shown on "Only this time", where changes
  still apply to the whole task and the sheet says so ("Gælder alle
  gange"). *(proposed default)*
- **AC-9** The task sheet (tap a task) lists the subtasks with a round
  tick each, in order. Ticking sends `MarkSubtask` at once (queued while
  offline, shown at once through `LocalApply`), and a second tap unticks.
- **AC-10** The single subtasks, each with its tick, are shown in the task
  sheet (the task's detailed view) and in Next, under the shown task's
  title, so the user can work through the steps there. Next shows no
  progress bar, since every subtask and its state is already visible.
  Today and Week never list the subtasks. *(owner, 2026-12-22)*
- **AC-11** Each time the user ticks the last unticked subtask on the
  phone while the occurrence is Planned (not Done, Skipped or Missed), the
  app asks "Er hele opgaven færdig?" with "Ja, færdig" (marks the main
  task done, as Done does) and "Ikke endnu" (nothing else happens). The
  answer is not stored: "Ikke endnu" does not stop the question from
  coming again after an untick and a new tick. The question comes only
  from the user's own tick in the open app, never from a change that
  arrives through sync (for example from a helper or another device).
  When the occurrence is already Done, ticking never asks. *(Tasks "Main
  task is marked separately"; proposed default)*
- **AC-12** Progress: while the setting "Vis fremskridt for delopgaver" is
  on (default on), a task with subtasks shows a thin progress bar under
  its title in Today (list) and Week, filled by the share of ticked
  subtasks. The setting is app-wide and kept on the server as a field of the view
  settings (saved with the existing view-settings action and returned in
  the change feed); view settings saved before it existed read it as on,
  and a client that sends no value keeps it on. *(owner,
  2026-12-22: progress bar in Today and Week, can be turned off, on by
  default; Tasks "Progress": app-wide setting)*
- **AC-13** Subtasks never ring: no notification, notification text or
  notification action mentions a subtask. *(Tasks "No own timing";
  privacy rule 1)*
- **AC-14** Screen readers read each subtask as its title with "færdig" or
  "ikke færdig", and the progress bar as "2 af 5 delopgaver færdige".

## Note for the helper slice (005)

Slice 005 is written in parallel. This slice needs one Flyway migration.
Its number is taken at build time as the next free one; whichever of the
two slices merges second renumbers (agreed between the threads on
2026-12-22).

## Open questions

None blocking. The proposed defaults above (limits, marks per occurrence,
editing on "Only this time") are for the owner to confirm in this PR. Where
subtasks and progress show was decided by the owner on 2026-12-22.
