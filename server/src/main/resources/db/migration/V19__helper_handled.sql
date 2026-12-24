-- Stow schema, version 19 (spec 005 AC-23, AC-36; tasks T-21): what the helper
-- has marked Handled in Attention.
--
-- helper_alerts.handled_at is when the helper marked the alert, null until
-- then. A Handled alert is no longer shown to the helper and does not close any
-- more; its row stays for the user's list of alerts.
ALTER TABLE helper_alerts
    ADD COLUMN handled_at DATETIME(6) NULL AFTER end_reason;

-- helper_handled: the times of tasks on the waiting list, and of tasks that
-- keep sliding, that the helper of connection_id has marked. kind is an
-- app.stow.server.helper.HandledKind name, and repeat_date says which time of
-- the task it is. It holds no text.
--
-- A WAITING row is removed when that time leaves the waiting list, so it is
-- unmarked if it comes there again. A SLIDING row stays. All of them go with
-- the connection.
CREATE TABLE helper_handled (
    connection_id BIGINT      NOT NULL,
    kind          VARCHAR(32) NOT NULL COLLATE utf8mb4_bin,
    task_id       VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    repeat_date   DATE        NOT NULL,
    PRIMARY KEY (connection_id, kind, task_id, repeat_date),
    CONSTRAINT fk_helper_handled_connection FOREIGN KEY (connection_id)
        REFERENCES helper_connections (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
