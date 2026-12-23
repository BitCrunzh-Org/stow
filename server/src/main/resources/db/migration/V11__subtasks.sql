-- Stow schema, version 11 (spec 006 AC-2 to AC-6; plan 006 "server"; tasks
-- T-2): subtasks, their done marks and their history.
--
-- subtasks is the ordered list of a task: position 0 is the first. A title
-- is 1 to 80 characters, trimmed (checked by SubtaskDto). It is task content
-- (design §8): never logged and never sent to a helper for a private task.
--
-- subtask_done holds one row per ticked subtask of one occurrence, named by
-- task and repeat date as an occurrence is, so a moved occurrence keeps its
-- marks and the next repeat starts with none. A mark goes with its subtask.
--
-- subtask_history is one row per subtask change (ADDED, RENAMED, REMOVED,
-- TICKED, UNTICKED) with who made it (an ActorDto name). repeat_date is the
-- occurrence of a tick or untick and NULL for a change to the list. Only ids,
-- enum names and dates: never a title.
--
-- Every row goes with its task (and so with the account). AC-3 rules as in
-- V1. Existing tasks have no subtasks; tasks and occurrences do not change.
CREATE TABLE subtasks (
    account_id BIGINT      NOT NULL,
    task_id    VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    id         VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    title      VARCHAR(80) NOT NULL,
    position   SMALLINT    NOT NULL,
    PRIMARY KEY (account_id, task_id, id),
    CONSTRAINT fk_subtasks_task FOREIGN KEY (account_id, task_id)
        REFERENCES tasks (account_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE subtask_done (
    account_id  BIGINT      NOT NULL,
    task_id     VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    repeat_date DATE        NOT NULL,
    subtask_id  VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    PRIMARY KEY (account_id, task_id, repeat_date, subtask_id),
    KEY ix_subtask_done_subtask (account_id, task_id, subtask_id),
    CONSTRAINT fk_subtask_done_subtask FOREIGN KEY (account_id, task_id, subtask_id)
        REFERENCES subtasks (account_id, task_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE subtask_history (
    account_id  BIGINT      NOT NULL,
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    task_id     VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    subtask_id  VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    change_kind VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    actor       VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    repeat_date DATE        NULL,
    made_at     DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_subtask_history_task (account_id, task_id, id),
    CONSTRAINT fk_subtask_history_task FOREIGN KEY (account_id, task_id)
        REFERENCES tasks (account_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
