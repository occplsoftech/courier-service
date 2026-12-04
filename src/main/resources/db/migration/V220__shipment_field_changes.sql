-- Every field a shipment edit changed: old and new value, who and when (owner, 2026-12-04). Append-only.
CREATE TABLE shipment_field_changes (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    shipment_id BINARY(16)    NOT NULL,
    change_set  BINARY(16)    NOT NULL,
    source      VARCHAR(20)   NOT NULL,
    field_name  VARCHAR(60)   NOT NULL,
    old_value   VARCHAR(1000) NULL,
    new_value   VARCHAR(1000) NULL,
    changed_by  BINARY(16)    NULL,
    changed_at  TIMESTAMP(6)  NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_shipment_field_changes_shipment (company_id, shipment_id, changed_at),
    CONSTRAINT fk_shipment_field_changes_shipment FOREIGN KEY (shipment_id)
        REFERENCES shipments (id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Shipment edits: one row per changed field, old -> new, who and when';
