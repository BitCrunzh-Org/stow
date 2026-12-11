-- Stow schema, version 2 (spec 002 AC-22, AC-3; ADR-0005): db-scheduler's job
-- table, with the columns db-scheduler 17 expects for MySQL and MariaDB.
--
-- AC-3 rules as in V1: InnoDB, utf8mb4, ids in utf8mb4_bin, points in time as
-- UTC DATETIME(6) (the server sets db-scheduler to always read and write them
-- in UTC). The scheduled re-plans (app.stow.server.jobs.ReplanJobs) keep only
-- the account id as task_instance and no task_data, never task text.
CREATE TABLE scheduled_tasks (
    task_name            VARCHAR(100) NOT NULL COLLATE utf8mb4_bin,
    task_instance        VARCHAR(100) NOT NULL COLLATE utf8mb4_bin,
    task_data            BLOB         NULL,
    execution_time       DATETIME(6)  NOT NULL,
    picked               BOOLEAN      NOT NULL,
    picked_by            VARCHAR(50)  NULL COLLATE utf8mb4_bin,
    last_success         DATETIME(6)  NULL,
    last_failure         DATETIME(6)  NULL,
    consecutive_failures INT          NULL,
    last_heartbeat       DATETIME(6)  NULL,
    version              BIGINT       NOT NULL,
    priority             SMALLINT     NULL,
    PRIMARY KEY (task_name, task_instance),
    KEY ix_scheduled_tasks_execution_time (execution_time),
    KEY ix_scheduled_tasks_last_heartbeat (last_heartbeat),
    KEY ix_scheduled_tasks_priority_execution_time (priority DESC, execution_time ASC)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
