-- Stow schema, version 3 (spec 002 AC-15, AC-3; owner answer to #57): an
-- occurrence the user re-planned by hand after it expired ignores its task's
-- Done by date from then on ("only this time"); the task keeps the date.
--
-- AC-3 rules as in V1. Existing occurrences keep the Done by rules.
ALTER TABLE occurrences
    ADD COLUMN ignores_done_by BOOLEAN NOT NULL DEFAULT FALSE AFTER postponed_to;
