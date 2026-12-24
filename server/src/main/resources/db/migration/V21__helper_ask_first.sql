-- Stow schema, version 21 (spec 005 AC-13; tasks T-16): "Ask me first", and
-- the tasks that wait for the user's answer.
--
-- helper_connections.ask_first: the user approves each task the helper adds
-- before it comes into the plan. It is off for the connections there are now,
-- and the server writes it for each new one.
ALTER TABLE helper_connections
    ADD COLUMN ask_first BOOLEAN NOT NULL DEFAULT FALSE AFTER quiet_end;
ALTER TABLE helper_connections
    ALTER COLUMN ask_first DROP DEFAULT;

-- helper_proposals: each row is a task the helper of connection_id wants to
-- add. It is no part of the plan. The row is removed when the user approves,
-- which adds the task, or declines, so then none of its text is left; and it
-- goes with the connection.
--
-- title and note are the task's own. task is the rest of it as TaskDto JSON:
-- the three can be too long together for one TEXT. All of it is task content:
-- never logged. ids rise within a connection, as its row is locked while a
-- proposal is made.
CREATE TABLE helper_proposals (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    connection_id BIGINT      NOT NULL,
    task_id       VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    title         TEXT        NOT NULL,
    note          TEXT        NULL,
    task          TEXT        NOT NULL COLLATE utf8mb4_bin,
    made_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_helper_proposals_task (connection_id, task_id),
    CONSTRAINT fk_helper_proposals_connection FOREIGN KEY (connection_id)
        REFERENCES helper_connections (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
