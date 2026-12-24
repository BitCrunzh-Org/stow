-- Stow schema, version 18 (spec 005 AC-35, AC-36, AC-40; tasks T-20): the
-- alerts made for helpers, and when the server last looked for new ones.
--
-- helper_alerts: each row is an alert of the connection connection_id, written
-- in the transaction of what it tells about. closed_at and end_reason are set
-- when it no longer holds; nothing else in it is ever changed. title is what
-- that time of the task was called when the alert was made, so it reads right
-- after a rename or when the task is deleted. It is task content: never
-- logged, and shown to the helper only while the task is shared.
--
-- kind is an app.stow.domain.helper.AlertKind name and end_reason an AlertEnd
-- name. repeat_date says which time of the task it is; alert_date, alert_time
-- and done_by are the ones the alert names, null when it names none. ids rise
-- within an account, as its row is locked while alerts are made.
--
-- The rows go with the user's account. They stay when the connection ends,
-- also with the helper's account: connection_id is then null.
CREATE TABLE helper_alerts (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    account_id    BIGINT      NOT NULL,
    connection_id BIGINT      NULL,
    kind          VARCHAR(32) NOT NULL COLLATE utf8mb4_bin,
    task_id       VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    repeat_date   DATE        NOT NULL,
    alert_date    DATE        NULL,
    alert_time    TIME        NULL,
    done_by       DATE        NULL,
    title         TEXT        NOT NULL,
    made_at       DATETIME(6) NOT NULL,
    closed_at     DATETIME(6) NULL,
    end_reason    VARCHAR(32) NULL COLLATE utf8mb4_bin,
    PRIMARY KEY (id),
    KEY ix_helper_alerts_account (account_id, id),
    KEY ix_helper_alerts_connection (connection_id, id),
    CONSTRAINT fk_helper_alerts_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_helper_alerts_connection FOREIGN KEY (connection_id)
        REFERENCES helper_connections (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- helper_connections.alerts_looked_at is when the server last looked for new
-- alerts, at first when the two were connected. A connection from before this
-- version gets the moment of the migration, so that old unmarked tasks give no
-- alerts.
ALTER TABLE helper_connections
    ADD COLUMN alerts_looked_at DATETIME(6) NULL AFTER paused_until;
UPDATE helper_connections SET alerts_looked_at = UTC_TIMESTAMP(6);
ALTER TABLE helper_connections
    MODIFY COLUMN alerts_looked_at DATETIME(6) NOT NULL;

-- Every look schedules the next one (app.stow.server.jobs.AlertJobs). This is
-- the first one of the connections there are now.
INSERT INTO scheduled_tasks (task_name, task_instance, execution_time, picked, version)
SELECT 'look-for-alerts', id, UTC_TIMESTAMP(6), FALSE, 1 FROM helper_connections;
