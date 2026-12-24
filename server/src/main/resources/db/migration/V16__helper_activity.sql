-- Stow schema, version 16 (spec 005 AC-40; tasks T-11): what helpers changed
-- in a user's plan, for the user's Activity list.
--
-- Each row is written in the transaction of the change itself and is never
-- changed. It keeps the text as it was then, so it reads right after a rename,
-- a deleted task, or the end of the connection: title is the task's title just
-- before the change (null for a change that is not about a task), subtask the
-- title of the ticked subtask, and nickname the helper's.
-- These are task content and names: never logged, and only for account_id.
--
-- kind is an app.stow.api.helper.HelperActivityKind name, and day the day that
-- belongs to it, if any. ids rise within an account, as its row is locked while
-- a change is made, so the list is read by id, newest first.
--
-- The rows go with the user's account. The helper's account is not named here,
-- so they stay when it is deleted.
CREATE TABLE helper_activity (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    account_id BIGINT       NOT NULL,
    kind       VARCHAR(32)  NOT NULL COLLATE utf8mb4_bin,
    title      TEXT         NULL,
    subtask    VARCHAR(80)  NULL,
    day        DATE         NULL,
    nickname   VARCHAR(100) NOT NULL,
    made_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_helper_activity_account (account_id, id),
    CONSTRAINT fk_helper_activity_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
