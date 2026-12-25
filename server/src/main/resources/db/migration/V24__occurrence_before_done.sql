-- Stow schema, version 24 (spec 003 AC-39a): a mark as done can be taken back.
--
-- before_done_status and before_done_waiting_since are what a DONE occurrence
-- was before its mark (as status and waiting_since); NULL when it is not DONE,
-- and for marks from before this version, whose place is not known.
-- taken_back_at is when a mark was last taken back; the grace period before the
-- task is re-planned starts again there. As waiting_since, both times are
-- wall-clock time in the user's time zone, not UTC.
--
-- AC-3 rules as in V1.
ALTER TABLE occurrences
    ADD COLUMN before_done_status VARCHAR(16) NULL COLLATE utf8mb4_bin AFTER override_own_reminder,
    ADD COLUMN before_done_waiting_since DATETIME(6) NULL AFTER before_done_status,
    ADD COLUMN taken_back_at DATETIME(6) NULL AFTER before_done_waiting_since;
