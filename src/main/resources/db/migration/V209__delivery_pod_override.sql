-- =============================================================================
-- V209 — Office override for delivering without POD
--
-- A delivery person (role DELIVERY_PERSON) can only close a delivery with a POD photo
-- captured by the app. Office staff may close one of their shipments without POD, but
-- only with a recorded reason: PHONE_BROKEN, UPLOAD_FAILED or OTHER (OTHER needs a note).
-- Table name is delivery_assignment (singular) per V19. All columns are nullable: NULL
-- reason means no override was used, which is every existing row.
-- =============================================================================

ALTER TABLE delivery_assignment
    ADD COLUMN pod_override_reason VARCHAR(20)  NULL,
    ADD COLUMN pod_override_note   VARCHAR(255) NULL,
    ADD COLUMN pod_override_by     BINARY(16)   NULL,
    ADD COLUMN pod_override_at     DATETIME(6)  NULL;
