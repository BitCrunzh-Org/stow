-- Stow schema, version 7 (spec 004 AC-3; plan 004 "Server", part 1): the
-- user's reminder settings and follow-up level (bundle time, gentle repeats,
-- titles on the lock screen, sound, Anchored daily care through Focus, and
-- the follow-up level), one row per account.
--
-- As view settings (V5), they are always read and written whole, so they are
-- one JSON text in the shared/api format (ReminderSettingsDto). They hold no
-- text, never task text. An account without a row has the defaults; the
-- server fills them in when it reads, so no row is written for existing
-- accounts or at sign-up. AC-3 rules as in V1.
CREATE TABLE reminder_settings (
    account_id BIGINT      NOT NULL,
    settings   TEXT        NOT NULL COLLATE utf8mb4_bin,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id),
    CONSTRAINT fk_reminder_settings_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
