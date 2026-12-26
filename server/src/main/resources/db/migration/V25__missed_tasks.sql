-- Stow schema, version 25 (spec 003 AC-41a, spec 001 AC-6 and AC-11): the user
-- chooses when missed tasks are re-planned.
--
-- missed_tasks is END_OF_DAY, END_OF_DAY_EXCEPT_DUE_TODAY or SAME_DAY. Users who
-- already have settings get the default choice. A wait of exactly 60 minutes, the
-- old default, becomes the new one, 30. That is logged as a change of the
-- settings, so that the phone hears of it and does not send 60 back.
--
-- AC-3 rules as in V1.
ALTER TABLE plan_settings
    ADD COLUMN missed_tasks VARCHAR(32) NOT NULL DEFAULT 'END_OF_DAY_EXCEPT_DUE_TODAY' COLLATE utf8mb4_bin
        AFTER busy_blocks;

ALTER TABLE plan_settings
    ALTER COLUMN missed_tasks DROP DEFAULT;

INSERT INTO change_log (account_id, seq, entity_kind, entity_id, deleted, changed_at)
SELECT s.account_id,
       COALESCE((SELECT MAX(c.seq) FROM change_log c WHERE c.account_id = s.account_id), 0) + 1,
       'SETTINGS',
       'settings',
       FALSE,
       UTC_TIMESTAMP(6)
FROM plan_settings s
WHERE s.grace_period_minutes = 60;

UPDATE plan_settings
SET grace_period_minutes = 30,
    updated_at = UTC_TIMESTAMP(6)
WHERE grace_period_minutes = 60;
