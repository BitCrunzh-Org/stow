-- Stow schema, version 8 (spec 004 AC-17 to AC-20; plan 004 "Server", part 2):
-- the user's answers to and dismissals of the check-in questions (did you go
-- to the appointment, this one keeps sliding, how did today feel), so a
-- question is never asked twice on any of the user's phones.
--
-- One row per account, kind, task and day; the first answer or dismissal is
-- kept. task_id is '' for a question about no task (DAY_FEELING), so the key
-- stays unique. It has no foreign key to tasks, so the answer outlives the
-- task (a question about a deleted task is never asked again anyway).
-- answer is a CheckInAnswer name, NULL when dismissed. Only ids, enum names
-- and dates: never task text. id numbers the rows for the change log. No row
-- is written for existing accounts or at sign-up. AC-3 rules as in V1.
CREATE TABLE check_ins (
    account_id   BIGINT      NOT NULL,
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    kind         VARCHAR(16) NOT NULL COLLATE utf8mb4_bin,
    task_id      VARCHAR(64) NOT NULL COLLATE utf8mb4_bin,
    check_date   DATE        NOT NULL,
    answer       VARCHAR(16) NULL COLLATE utf8mb4_bin,
    created_at   DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_check_ins_key (account_id, kind, task_id, check_date),
    CONSTRAINT fk_check_ins_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
