-- Stow schema, version 17 (spec 005 AC-34, AC-40; tasks T-12): which push made
-- a move, and how many tasks a push by a helper moved.
--
-- moves.pushed_by and moves.push_action_id are the account that sent the
-- PushRestOfToday and the client action id it chose, on every move made by
-- that push; null on all other moves, and on those of pushes before this
-- version. With them a whole push is undone without naming its moves. The
-- moves stay when a helper's account is deleted.
--
-- helper_activity.task_count is how many times of tasks a push moved or its
-- undo put back; null for every other kind.
ALTER TABLE moves
    ADD COLUMN pushed_by      BIGINT      NULL,
    ADD COLUMN push_action_id VARCHAR(64) NULL COLLATE utf8mb4_bin,
    ADD KEY ix_moves_push (pushed_by, push_action_id),
    ADD CONSTRAINT fk_moves_pushed_by FOREIGN KEY (pushed_by) REFERENCES accounts (id) ON DELETE SET NULL;

ALTER TABLE helper_activity
    ADD COLUMN task_count INT NULL AFTER day;
