-- Stow schema, version 22 (spec 005 AC-12, AC-40, AC-41; tasks T-19): what the
-- user can see about their helper.
--
-- tasks.added_by_name, moves.moved_by_name and helper_alerts.nickname are the
-- nickname the helper had when they added the task, made the move or were sent
-- the alert. They are written once, so they stay after a new nickname, the end
-- of the connection and the deletion of the helper's account. Null on a task or
-- move that is not by a helper. Names are shown to the user only (account_id),
-- and never logged.
ALTER TABLE tasks
    ADD COLUMN added_by_name VARCHAR(100) NULL AFTER added_by_helper;
ALTER TABLE moves
    ADD COLUMN moved_by_name VARCHAR(100) NULL AFTER actor;
ALTER TABLE helper_alerts
    ADD COLUMN nickname VARCHAR(100) NULL AFTER title;

-- What there is gets the names as far as they are known. A task has the account
-- that added it, and an alert its connection, unless that has ended.
UPDATE tasks
    JOIN accounts ON accounts.id = tasks.added_by_helper
SET tasks.added_by_name = accounts.nickname;
UPDATE helper_alerts
    JOIN helper_connections ON helper_connections.id = helper_alerts.connection_id
    JOIN accounts ON accounts.id = helper_connections.helper_id
SET helper_alerts.nickname = accounts.nickname;

-- A move does not have the account. But each change by a helper is in
-- helper_activity with their nickname (V16), under a time just before that of
-- its moves, so the latest entry up to the move is about the same helper.
UPDATE moves
SET moved_by_name = (
    SELECT helper_activity.nickname
    FROM helper_activity
    WHERE helper_activity.account_id = moves.account_id
      AND helper_activity.made_at <= moves.made_at
    ORDER BY helper_activity.made_at DESC, helper_activity.id DESC
    LIMIT 1
)
WHERE actor = 'HELPER';

-- helper_connections.last_active is the last day, where the user is, on which
-- the helper used the plan; null before the first time. Only the day is kept,
-- and it goes with the connection.
ALTER TABLE helper_connections
    ADD COLUMN last_active DATE NULL AFTER ask_first;
