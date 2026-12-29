-- A cancelled final invoice gives its number back: if 001 is cancelled, the next final invoice is 001 (owner, 2026-12-29).
-- Invoices cancelled before this still hold theirs. They are kept on record marked, "2026-27/DEC/001 (cancelled)", as
-- cancelling does from now on. Invoices numbered before the series (BIyymm-nnnn) have no running number and are left alone.
-- Safe to run again: a released row has no series_no and no longer matches.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
UPDATE customer_invoices
   SET invoice_number = CONCAT(invoice_number, ' (cancelled)'),
       series_fy = NULL,
       series_no = NULL
 WHERE status = 'CANCELLED'
   AND series_no IS NOT NULL;
