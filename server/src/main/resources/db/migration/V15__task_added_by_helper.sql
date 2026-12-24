-- Stow schema, version 15 (spec 005 AC-30; tasks T-11): who added a task.
--
-- tasks.added_by_helper is the account id of the helper who added the task,
-- null when the user did. It is set once, when the task is added, and an edit
-- by anyone leaves it. With "Only tasks they added" a helper may edit and
-- delete the tasks with their own id here, so not those of an earlier helper.
-- The task stays when that helper's account is deleted.
--
-- A move by a helper needs no change here: moves.actor is then HELPER.
ALTER TABLE tasks
    ADD COLUMN added_by_helper BIGINT NULL AFTER is_private,
    ADD KEY ix_tasks_added_by_helper (added_by_helper),
    ADD CONSTRAINT fk_tasks_added_by_helper FOREIGN KEY (added_by_helper) REFERENCES accounts (id) ON DELETE SET NULL;
