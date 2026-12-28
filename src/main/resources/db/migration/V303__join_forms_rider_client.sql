-- =============================================================================
-- V303 - Join with us: delivery partner (rider) and business client forms
--
-- partner_applications.kind has allowed RIDER and BUSINESS_CLIENT since V223. These are the answers only those two
-- forms ask; all optional, so franchise applications and older rows are untouched. No licence or identity numbers.
-- =============================================================================

ALTER TABLE partner_applications
    -- RIDER. BICYCLE | MOTORCYCLE | ELECTRIC | THREE_WHEELER | VAN | NONE
    ADD COLUMN vehicle_type        VARCHAR(20)  NULL,
    ADD COLUMN has_driving_licence BOOLEAN      NULL,
    ADD COLUMN has_smartphone      BOOLEAN      NULL,
    -- FULL_TIME | PART_TIME
    ADD COLUMN work_type           VARCHAR(20)  NULL,
    ADD COLUMN can_start           VARCHAR(40)  NULL,
    -- BUSINESS_CLIENT
    ADD COLUMN designation         VARCHAR(100) NULL,
    ADD COLUMN goods_type          VARCHAR(200) NULL,
    ADD COLUMN usual_weight        VARCHAR(40)  NULL,
    -- Comma-separated: DOMESTIC_PARCEL, DOCUMENT, COD, REVERSE_PICKUP, HEAVY_CARGO, INTERNATIONAL
    ADD COLUMN client_services     VARCHAR(150) NULL,
    ADD COLUMN ships_to            VARCHAR(40)  NULL,
    ADD KEY idx_partner_app_company_kind (company_id, kind, status);
