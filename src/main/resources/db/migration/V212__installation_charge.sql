-- =============================================================================
-- V212 — Installation at delivery
--
-- A business customer can ask for installation when booking in the portal. The delivery
-- person records at delivery whether it was installed; if so the customer is charged the
-- Charges Master's "Installation Charges" rate (company-wide or the customer's own):
-- debited from the wallet when the booking was paid from it, otherwise added to the
-- shipment's charges for the invoice.
--
-- shipments.installation_status: NULL = not recorded yet, INSTALLED or NOT_INSTALLED.
-- portal_bookings.installation_charged_at: set once the wallet was debited (never twice).
-- =============================================================================

ALTER TABLE booking_charge_rates
    DROP CHECK ck_booking_charge_code;

ALTER TABLE booking_charge_rates
    ADD CONSTRAINT ck_booking_charge_code CHECK (charge_code IN
        ('HANDLING', 'PICKUP', 'DELIVERY', 'AWB', 'GREEN_TAX', 'REVERSE_PICKUP', 'COD', 'OTHER',
         'INSURANCE', 'APPOINTMENT', 'TO_PAY', 'INSTALLATION'));

ALTER TABLE shipments
    ADD COLUMN installation_required    BOOLEAN        NOT NULL DEFAULT FALSE,
    ADD COLUMN installation_status      VARCHAR(20)    NULL,
    ADD COLUMN installation_charge      DECIMAL(19, 4) NULL,
    ADD COLUMN installation_recorded_at DATETIME(6)    NULL,
    ADD CONSTRAINT ck_shipment_installation_status
        CHECK (installation_status IS NULL OR installation_status IN ('INSTALLED', 'NOT_INSTALLED'));

ALTER TABLE portal_bookings
    ADD COLUMN installation_charge     DECIMAL(14, 2) NULL,
    ADD COLUMN installation_charged_at DATETIME(6)    NULL;
