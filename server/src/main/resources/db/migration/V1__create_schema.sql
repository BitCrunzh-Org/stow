-- Stow schema, version 1 (spec 002 AC-3, ADR-0005).
--
-- Rules: InnoDB, utf8mb4; ids, hashes and codes use utf8mb4_bin, other text
-- utf8mb4_unicode_ci. Points in time are UTC DATETIME(6); calendar days and
-- times of day from the user's plan are DATE and TIME, as in shared/domain.
-- Durations are whole minutes. Enum values are the Kotlin enum names.
-- Every user table is keyed by account_id, so every query can be scoped to the
-- signed-in user (AC-13), and is removed with the account (ON DELETE CASCADE).
-- Task text (title, note) is never indexed.

-- Privacy rule 1 / AC-7: email, nickname and when it was created, nothing else.
-- The email is stored trimmed and lower-cased by the server and compared
-- byte for byte (utf8mb4_bin), which makes it case-insensitive without the
-- accent and width equivalences of a _ci collation, so a look-alike address
-- can never match another person's account.
CREATE TABLE accounts (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    email      VARCHAR(254) NOT NULL COLLATE utf8mb4_bin,
    nickname   VARCHAR(100) NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_accounts_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- AC-8: only the SHA-256 hash of the session token is stored. A session ends
-- after 90 days without use (owner decision on #46), measured from last_used_at.
CREATE TABLE sessions (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    token_hash   BINARY(32)  NOT NULL,
    account_id   BIGINT      NOT NULL,
    created_at   DATETIME(6) NOT NULL,
    last_used_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_sessions_token_hash (token_hash),
    KEY ix_sessions_account (account_id),
    KEY ix_sessions_last_used_at (last_used_at),
    CONSTRAINT fk_sessions_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- AC-6: only the SHA-256 hash of the link token; usable once, until expires_at.
-- The email is normalised as in accounts. Not tied to an account, because the
-- first link for an address comes before its account (AC-7).
CREATE TABLE sign_in_tokens (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    token_hash BINARY(32)   NOT NULL,
    email      VARCHAR(254) NOT NULL COLLATE utf8mb4_bin,
    created_at DATETIME(6)  NOT NULL,
    expires_at DATETIME(6)  NOT NULL,
    used_at    DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_sign_in_tokens_token_hash (token_hash),
    KEY ix_sign_in_tokens_expires_at (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- app.stow.domain.Task. Sealed fields are split into a kind and its values:
-- repeat_kind (RepeatRule subclass) with repeat_n (EveryNDays.n,
-- MonthlyOnDay.day) and repeat_weekdays (Weekdays.days, comma-separated
-- DayOfWeek names); cancel_near_kind (FOLLOW_USER, OFF, DAYS) with
-- cancel_near_days.
CREATE TABLE tasks (
    account_id                 BIGINT      NOT NULL,
    id                         VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    title                      TEXT        NOT NULL,
    note                       TEXT        NULL,
    start_date                 DATE        NOT NULL,
    task_type                  VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    time_mode                  VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    fixed_time                 TIME        NULL,
    preferred_time             VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    duration_minutes           INT         NOT NULL,
    anchored                   BOOLEAN     NOT NULL,
    priority                   VARCHAR(8)  NOT NULL COLLATE utf8mb4_bin,
    energy                     TINYINT     NOT NULL,
    rest_after_minutes         INT         NOT NULL,
    repeat_kind                VARCHAR(20) NOT NULL COLLATE utf8mb4_bin,
    repeat_n                   SMALLINT    NULL,
    repeat_weekdays            VARCHAR(80) NULL COLLATE utf8mb4_bin,
    cancel_near_kind           VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    cancel_near_days           INT         NULL,
    done_by                    DATE        NULL,
    auto_move_off              BOOLEAN     NOT NULL,
    alert_helper_after_minutes INT         NULL,
    if_not_done                VARCHAR(24) NOT NULL COLLATE utf8mb4_bin,
    is_private                 BOOLEAN     NOT NULL,
    created_at                 DATETIME(6) NOT NULL,
    updated_at                 DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id, id),
    CONSTRAINT fk_tasks_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- app.stow.domain.Occurrence. repeat_date is the date the repeat rule gave
-- this occurrence; planned_date is where it is now, after any moves. One
-- occurrence per task and repeat date, so a moved occurrence is never
-- created again. waiting_since is the domain's LocalDateTime: wall-clock time
-- in the user's time zone (plan_settings.time_zone), not UTC.
CREATE TABLE occurrences (
    account_id    BIGINT      NOT NULL,
    id            VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    task_id       VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    repeat_date   DATE        NOT NULL,
    planned_date  DATE        NOT NULL,
    planned_time  TIME        NULL,
    status        VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    move_count    INT         NOT NULL,
    hand_placed   BOOLEAN     NOT NULL,
    waiting_since DATETIME(6) NULL,
    not_moved     BOOLEAN     NOT NULL,
    postponed_to  TIME        NULL,
    updated_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id, id),
    UNIQUE KEY uq_occurrences_task_repeat_date (account_id, task_id, repeat_date),
    KEY ix_occurrences_planned_date (account_id, planned_date),
    CONSTRAINT fk_occurrences_task FOREIGN KEY (account_id, task_id)
        REFERENCES tasks (account_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- UserSettings, DayLimits, WakingHours, TimesOfDay and the BusyBlock list, one
-- row per account. Plan settings are always read and written whole and never
-- queried by their parts, so the nested structures are JSON text in the
-- shared/api format. time_zone is the IANA name the phone reports (#44).
CREATE TABLE plan_settings (
    account_id                   BIGINT      NOT NULL,
    time_zone                    VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    grace_period_minutes         INT         NOT NULL,
    look_ahead_days              INT         NOT NULL,
    auto_move                    BOOLEAN     NOT NULL,
    cancel_near_next_repeat_days INT         NULL,
    ask_after_moves              INT         NOT NULL,
    late_marking_days            INT         NOT NULL,
    times_of_day                 TEXT        NOT NULL COLLATE utf8mb4_bin,
    waking_hours                 TEXT        NOT NULL COLLATE utf8mb4_bin,
    day_limits                   TEXT        NOT NULL COLLATE utf8mb4_bin,
    busy_blocks                  TEXT        NOT NULL COLLATE utf8mb4_bin,
    updated_at                   DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id),
    CONSTRAINT fk_plan_settings_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- app.stow.planner.Move, for move history (AC-21) and undo. to_kind is SLOT,
-- WAITING, CANCELLED or EXPIRED (to_date and to_time only for SLOT). reason is
-- the MoveReason name, with reason_date (NearNextRepeat.nextDate) or
-- reason_task_id (MadeRoomFor.taskId, kept even after that task is deleted).
CREATE TABLE moves (
    account_id     BIGINT      NOT NULL,
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    task_id        VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    from_date      DATE        NOT NULL,
    from_time      TIME        NULL,
    to_kind        VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    to_date        DATE        NULL,
    to_time        TIME        NULL,
    reason         VARCHAR(24) NOT NULL COLLATE utf8mb4_bin,
    reason_date    DATE        NULL,
    reason_task_id VARCHAR(64) NULL COLLATE utf8mb4_bin,
    actor          VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    made_at        DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_moves_task (account_id, task_id, id),
    CONSTRAINT fk_moves_task FOREIGN KEY (account_id, task_id)
        REFERENCES tasks (account_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- app.stow.planner.Signal.
CREATE TABLE signals (
    account_id  BIGINT      NOT NULL,
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    task_id     VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    kind        VARCHAR(32) NOT NULL COLLATE utf8mb4_bin,
    signal_date DATE        NOT NULL,
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_signals_task (account_id, task_id, kind),
    CONSTRAINT fk_signals_task FOREIGN KEY (account_id, task_id)
        REFERENCES tasks (account_id, id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- AC-14: an action id is applied once per account; a repeat gets the stored
-- result. outcome is APPLIED or REJECTED; reject_reason is the RejectReason.
CREATE TABLE applied_actions (
    account_id       BIGINT      NOT NULL,
    client_action_id VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    outcome          VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    reject_reason    VARCHAR(40) NULL COLLATE utf8mb4_bin,
    applied_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id, client_action_id),
    CONSTRAINT fk_applied_actions_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- AC-19: seq grows per account and is the sync cursor. entity_kind is TASK,
-- OCCURRENCE, MOVE or SETTINGS; deleted marks a tombstone. No foreign key to
-- the entity, because tombstones outlive it.
CREATE TABLE change_log (
    account_id  BIGINT      NOT NULL,
    seq         BIGINT      NOT NULL,
    entity_kind VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    entity_id   VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    deleted     BOOLEAN     NOT NULL,
    changed_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id, seq),
    KEY ix_change_log_entity (account_id, entity_kind, entity_id),
    CONSTRAINT fk_change_log_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
