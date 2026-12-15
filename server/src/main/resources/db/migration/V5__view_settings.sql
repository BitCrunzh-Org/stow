-- Stow schema, version 5 (spec 003 AC-49, AC-35; plan 003 "View settings
-- (AC-49, OQ-7 b)"): the user's view settings (start view, hidden views,
-- calendar on or off, each view's detail switches), one row per account.
--
-- They are always read and written whole and never queried by their parts,
-- so they are one JSON text in the shared/api format (ViewSettingsDto). They
-- hold switches only, never task text. An account without a row has the
-- defaults; the server fills them in when it reads, so no row is written at
-- sign-up. AC-3 rules as in V1.
CREATE TABLE view_settings (
    account_id BIGINT      NOT NULL,
    settings   TEXT        NOT NULL COLLATE utf8mb4_bin,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id),
    CONSTRAINT fk_view_settings_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
