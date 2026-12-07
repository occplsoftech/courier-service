-- =============================================================================
-- V226 - Join with us: revised franchise form
--
-- The revised onboarding requirement adds:
--   * zone and taluka of the office PIN code and of every serviceable PIN code (from the pincode master);
--   * annual income; office yes/no and its area; vehicles yes/no and their counts; staff count;
--   * the reason for choosing OCCPL (mandatory on the form);
--   * per PIN code, the 1st and 2nd delivery cut-off times when Premium / Document is offered there;
--   * two more franchise types, FRANCHISE (under a Super Franchise) and BOOKING_COUNTER (counter booking only):
--     franchise_type is a VARCHAR, so no change is needed for them.
-- Aadhaar and other identity documents stay with the KYC stage, for shortlisted applicants only.
-- =============================================================================

ALTER TABLE partner_applications
    ADD COLUMN office_zone        VARCHAR(150)  NULL AFTER office_area,
    ADD COLUMN office_taluka      VARCHAR(150)  NULL AFTER office_zone,
    ADD COLUMN annual_income      VARCHAR(40)   NULL AFTER monthly_turnover,
    ADD COLUMN has_office         BOOLEAN       NULL AFTER udyam_number,
    ADD COLUMN office_area_sqft   INT           NULL AFTER has_office,
    ADD COLUMN has_vehicles       BOOLEAN       NULL AFTER office_area_sqft,
    ADD COLUMN two_wheelers       INT           NULL AFTER has_vehicles,
    ADD COLUMN three_wheelers     INT           NULL AFTER two_wheelers,
    ADD COLUMN four_wheelers      INT           NULL AFTER three_wheelers,
    ADD COLUMN staff_count        INT           NULL AFTER four_wheelers,
    ADD COLUMN reason             VARCHAR(2000) NULL AFTER staff_count;

ALTER TABLE partner_application_pincodes
    ADD COLUMN zone                 VARCHAR(150) NULL AFTER pincode,
    ADD COLUMN taluka               VARCHAR(150) NULL AFTER area,
    ADD COLUMN first_cutoff_time    TIME         NULL AFTER services,
    ADD COLUMN second_cutoff_time   TIME         NULL AFTER first_cutoff_time;
