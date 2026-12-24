-- Which time of its task a KEEPS_SLIDING signal is about (spec 005 AC-39), named
-- as everywhere by its repeat date. Its signal_date does not tell once the task
-- has moved on. Null for the other kinds, and for signals stored before this.
ALTER TABLE signals
    ADD COLUMN repeat_date DATE NULL AFTER signal_date;
