-- Recalculate Charges register: each shipment's charges, before and after, as shown in the preview
-- (JSON list of {code, label, before, after}). Older runs have none.
ALTER TABLE charge_recalculation_run_lines ADD COLUMN charge_details TEXT NULL;
