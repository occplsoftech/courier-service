-- Bulk Shipment Correction: a company admin re-dates a step of a shipment's timeline by adding a new entry
-- (date_correction) and marking the entry it replaces superseded. Rows are never edited otherwise or removed.
ALTER TABLE shipment_status_history
    ADD COLUMN superseded BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN date_correction BOOLEAN NOT NULL DEFAULT FALSE;
