-- =============================================================================
-- V241 - Shift end and each person's own weekly off.
--
-- The end of the shift gives "early going" (last Out before it) and overtime (last Out after it, or every hour worked
-- on a weekly off). A shift whose end is not after its start ends the next day (night shift).
-- =============================================================================

ALTER TABLE attendance_settings
    ADD COLUMN shift_end TIME NOT NULL DEFAULT '18:00:00' AFTER shift_start;

-- One person's own shift end and weekly off; null = the company's. weekly_off '' = no weekly off at all.
ALTER TABLE users
    ADD COLUMN shift_end  TIME        NULL AFTER shift_start,
    ADD COLUMN weekly_off VARCHAR(80) NULL AFTER shift_end;
