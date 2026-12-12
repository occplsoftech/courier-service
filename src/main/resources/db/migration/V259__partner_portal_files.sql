-- Vendor billing phase 7: the partner portal. A delivery partner's branch manager accepts or disputes its statement
-- and sends its GST invoice; a dispute may carry a photo and an invoice its file (stored in object storage).
ALTER TABLE line_disputes
    ADD COLUMN evidence_url      VARCHAR(500) NULL COMMENT 'Photo or PDF the partner attached (object storage URL)' AFTER partner_amount,
    ADD COLUMN raised_by_partner BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'Raised by the partner in the portal, not by an admin for them' AFTER evidence_url;

ALTER TABLE partner_invoices
    ADD COLUMN file_url          VARCHAR(500) NULL COMMENT 'The invoice file (object storage URL)' AFTER mismatch,
    ADD COLUMN sent_by_partner   BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'Sent by the partner in the portal' AFTER file_url;
