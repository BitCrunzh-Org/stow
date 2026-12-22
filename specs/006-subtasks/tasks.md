# 006 — Subtasks: tasks

- [ ] **T-1 Subtasks in domain and API** — `Subtask`, `SubtaskDto`,
      `TaskDto.subtasks`, `OccurrenceDto.subtasksDone`, `MarkSubtask`,
      `ViewSettingsDto.subtaskProgress` (default on), validation.
      *(AC-1, AC-2, AC-3, AC-5, AC-12 field)* — runs in: sandbox
- [ ] **T-2 Server: storing, actions, feed, history** — migration, store,
      `MarkSubtask`, edit diff, history rows, no text in logs; store and
      return the progress switch, old rows read as on. *(AC-2 … AC-7,
      AC-12 server side)* — runs in: sandbox
- [ ] **T-3 Phone store and sync** — store, `LocalApply`, progress.
      *(AC-4, AC-5, AC-9, AC-12)* — runs in: sandbox
- [ ] **T-4 Editing subtasks** — the "Delopgaver" section in the add and
      edit sheet. *(AC-8)* — runs in: sandbox
- [ ] **T-5 Ticking, progress and the done question** — tick list in the
      task sheet and Next, progress bar in Today and Week, "Er hele opgaven
      færdig?", the progress switch, screen-reader labels. *(AC-9 … AC-14)*
      — runs in: sandbox
