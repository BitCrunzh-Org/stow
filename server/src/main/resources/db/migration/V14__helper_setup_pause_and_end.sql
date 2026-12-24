-- Stow schema, version 14 (spec 005 AC-14 to AC-16; tasks T-7): setup rights,
-- pausing the helper, and telling the other side that a connection has ended.
--
-- helper_connections.setup_until is the moment the temporary setup rights end,
-- null for none. paused_until is the day the user chose; the pause ends when
-- that day starts in the time zone the user is in then, so it is kept as a day
-- and not as a moment. Null is no pause. Either may be in the past, which is
-- the same as null.
ALTER TABLE helper_connections
    ADD COLUMN setup_until  DATETIME(6) NULL AFTER waiting,
    ADD COLUMN paused_until DATE        NULL AFTER setup_until;

-- helper_end_notes: "Your connection with <nickname> has ended", for account_id
-- until their page has shown it; then the row is deleted. for_helper tells
-- whether they were the helper or the user of that connection. nickname is the
-- other side's when it ended, so the note does not depend on their account.
CREATE TABLE helper_end_notes (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    account_id BIGINT       NOT NULL,
    for_helper BOOLEAN      NOT NULL,
    nickname   VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_helper_end_notes_account (account_id),
    CONSTRAINT fk_helper_end_notes_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
