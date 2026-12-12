-- Vendor billing phase 8: the forwarding manifest. Seal and transport mode at handover, a vendor collecting from our
-- office confirmed by an OTP sent to the vendor, the vendor hub's box check-in with short and excess boxes, and a photo
-- of the reading when a box's weight is typed by hand (docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
ALTER TABLE manifests
    ADD COLUMN seal_number           VARCHAR(40)  NULL COMMENT 'Seal on the co-loader vehicle or bag' AFTER bags_count,
    ADD COLUMN transport_mode        VARCHAR(10)  NULL COMMENT 'ROAD, RAIL or AIR' AFTER seal_number,
    ADD COLUMN vendor_pickup_user_id BINARY(16)   NULL COMMENT 'Vendor user whose OTP confirmed the pickup from our office' AFTER transport_mode,
    ADD COLUMN vendor_pickup_at      TIMESTAMP(6) NULL AFTER vendor_pickup_user_id,
    ADD COLUMN hub_received_at       TIMESTAMP(6) NULL COMMENT 'Boxes checked in at the vendor hub' AFTER vendor_pickup_at,
    ADD COLUMN hub_received_by       BINARY(16)   NULL AFTER hub_received_at,
    ADD CONSTRAINT ck_manifest_transport_mode CHECK (transport_mode IS NULL OR transport_mode IN ('ROAD', 'RAIL', 'AIR'));

ALTER TABLE shipment_boxes
    ADD COLUMN weigh_source    VARCHAR(10)  NULL COMMENT 'SCALE or MANUAL' AFTER weighed_by,
    ADD COLUMN weigh_photo_url VARCHAR(500) NULL COMMENT 'Photo of the reading when the weight was typed by hand' AFTER weigh_source,
    ADD CONSTRAINT ck_shipment_box_weigh_source CHECK (weigh_source IS NULL OR weigh_source IN ('SCALE', 'MANUAL'));

CREATE TABLE manifest_box_exceptions (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    manifest_id BINARY(16)   NOT NULL,
    kind        VARCHAR(10)  NOT NULL COMMENT 'SHORT: on the manifest, not scanned in; EXCESS: scanned in, not on it',
    label       VARCHAR(80)  NOT NULL COMMENT 'The box label as printed or as scanned',
    box_id      BINARY(16)   NULL,
    shipment_id BINARY(16)   NULL,
    resolved_at TIMESTAMP(6) NULL,
    resolved_by BINARY(16)   NULL,
    resolution  VARCHAR(300) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_manifest_box_exception (manifest_id, kind, label),
    KEY idx_manifest_box_exception_open (company_id, resolved_at, created_at),
    CONSTRAINT fk_manifest_box_exception_manifest FOREIGN KEY (manifest_id) REFERENCES manifests (id) ON DELETE RESTRICT,
    CONSTRAINT ck_manifest_box_exception_kind CHECK (kind IN ('SHORT', 'EXCESS'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Short and excess boxes found when a vendor hub checks a manifest in';
