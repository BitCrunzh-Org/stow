-- Stow schema, version 10 (spec 003 AC-52; ADR-0016; tasks T-38): the
-- task's pictogram.
--
-- tasks.pictogram is the Mulberry file name of the task's picture, format
-- [a-z0-9_]{1,64} (checked by TaskDto), or NULL for none. It is task content
-- (design §8): never logged and never sent to a helper for a private task.
--
-- AC-3 rules as in V1. Existing tasks have no pictogram. Only tasks changes.
ALTER TABLE tasks
    ADD COLUMN pictogram VARCHAR(64) NULL DEFAULT NULL COLLATE utf8mb4_bin AFTER own_reminder;
