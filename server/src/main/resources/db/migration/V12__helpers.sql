-- Stow schema, version 12 (spec 005 AC-6, AC-7, AC-9; plan 005 "Server",
-- "Tokens"; tasks T-3): a user's invitation to a helper, the connection
-- between the two, and the permissions a helper has asked for.
--
-- In all three, permissions is a set of app.stow.domain.helper.Permission
-- names, comma-separated. No email, nickname or task text is stored here.
--
-- helper_invitations holds the one invitation of a user (account_id) that can
-- still be used. The row is deleted when it is replaced, cancelled, accepted
-- or ended by wrong codes, so none of these can be told from an unknown one.
-- Only hashes are stored: token_hash is the SHA-256 of the link token, and
-- code_hash of the token followed by the code, so the code cannot be found by
-- trying all codes. helper_id is the helper who typed the right code; from
-- then on the invitation is for them only. It goes with either account.
CREATE TABLE helper_invitations (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    account_id  BIGINT       NOT NULL,
    token_hash  BINARY(32)   NOT NULL,
    code_hash   BINARY(32)   NOT NULL,
    permissions VARCHAR(255) NOT NULL COLLATE utf8mb4_bin,
    wrong_codes INT          NOT NULL,
    helper_id   BIGINT       NULL,
    created_at  DATETIME(6)  NOT NULL,
    expires_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_helper_invitations_account (account_id),
    UNIQUE KEY uq_helper_invitations_token_hash (token_hash),
    KEY ix_helper_invitations_helper (helper_id),
    CONSTRAINT fk_helper_invitations_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_helper_invitations_helper FOREIGN KEY (helper_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- helper_connections: the unique keys give each user (account_id) at most one
-- helper and each helper at most one user (AC-9). A connection that has ended
-- is deleted. While waiting is true the user has not settled what the helper
-- asked for: permissions is then only what was offered, and gives no access.
CREATE TABLE helper_connections (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    account_id  BIGINT       NOT NULL,
    helper_id   BIGINT       NOT NULL,
    permissions VARCHAR(255) NOT NULL COLLATE utf8mb4_bin,
    waiting     BOOLEAN      NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_helper_connections_account (account_id),
    UNIQUE KEY uq_helper_connections_helper (helper_id),
    CONSTRAINT fk_helper_connections_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_helper_connections_helper FOREIGN KEY (helper_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- helper_requests: the open request of a connection, at most one; permissions
-- is the whole set the helper would like to have. It goes with the connection.
CREATE TABLE helper_requests (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    connection_id BIGINT       NOT NULL,
    permissions   VARCHAR(255) NOT NULL COLLATE utf8mb4_bin,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_helper_requests_connection (connection_id),
    CONSTRAINT fk_helper_requests_connection FOREIGN KEY (connection_id)
        REFERENCES helper_connections (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
