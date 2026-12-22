-- Stow schema, version 6 (spec 004 AC-1, AC-2; plan 004 "Server"): reminder
-- fields on tasks.
--
-- tasks.remind_before is app.stow.domain.RemindBefore (AT_TIME, MIN_5 …
-- MIN_60): when a fixed-time task reminds. tasks.own_reminder is the clock
-- time of the user's own reminder, only on a task open for the day.
-- occurrences.override_own_reminder is the own reminder changed for one time
-- ("only this time"); NULL means "same as the series".
--
-- AC-3 rules as in V1. Existing tasks remind at the time and have no own
-- reminder; existing occurrences have no changed own reminder.
ALTER TABLE tasks
    ADD COLUMN remind_before VARCHAR(8) NOT NULL DEFAULT 'AT_TIME' COLLATE utf8mb4_bin AFTER is_private,
    ADD COLUMN own_reminder  TIME       NULL AFTER remind_before;

ALTER TABLE occurrences
    ADD COLUMN override_own_reminder TIME NULL AFTER override_note;
