-- Stow schema, version 9 (spec 004 AC-3, AC-4a; tasks T-4a): the switch
-- "remind me of tasks without a time" (ReminderSettingsDto.openTaskReminders),
-- one setting for all such tasks (OQ-4), off by default.
--
-- Reminder settings are one JSON text (V7), so no column is added. Settings
-- stored before this version are written with the switch off explicitly, and
-- every other setting is kept. An account without a row still reads the
-- defaults (switch off). Only reminder_settings changes.
UPDATE reminder_settings
SET settings = JSON_SET(settings, '$.openTaskReminders', false)
WHERE JSON_VALID(settings);
