-- Stow schema, version 13 (spec 005 AC-11; tasks T-7): what the helper has
-- been told about their permissions.
--
-- helper_connections.shown_permissions is the set of permissions last shown
-- to the helper, stored as permissions is (V12). The difference between the
-- two is what the helper is told has changed. It gives no access.
--
-- Helpers connected before this version are told of no change. There is no
-- default, so a new connection must say what the helper was shown.
ALTER TABLE helper_connections
    ADD COLUMN shown_permissions VARCHAR(255) NOT NULL DEFAULT '' COLLATE utf8mb4_bin AFTER permissions;

UPDATE helper_connections SET shown_permissions = permissions;

ALTER TABLE helper_connections
    ALTER COLUMN shown_permissions DROP DEFAULT;
