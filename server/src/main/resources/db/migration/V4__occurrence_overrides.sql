-- Stow schema, version 4 (spec 003 AC-48; plan 003 "Per-occurrence edits";
-- OQ-4 (b) #73): the values the user changed for one time of a task, "only
-- this time". NULL in a column means "same as the series"; all NULL means the
-- occurrence has no changes.
--
-- AC-3 rules as in V1: task text (title, note) is never indexed. Existing
-- occurrences have no changes.
ALTER TABLE occurrences
    ADD COLUMN override_title            TEXT    NULL AFTER ignores_done_by,
    ADD COLUMN override_energy           TINYINT NULL AFTER override_title,
    ADD COLUMN override_duration_minutes INT     NULL AFTER override_energy,
    ADD COLUMN override_note             TEXT    NULL AFTER override_duration_minutes;
