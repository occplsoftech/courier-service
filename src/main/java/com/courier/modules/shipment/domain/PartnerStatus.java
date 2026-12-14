package com.courier.modules.shipment.domain;

/**
 * The outside courier's latest status of a shipment handed to a co-loader, as Shipway last reported it.
 * {@code at}: the courier's own time, as sent; {@code outcome}: NONE, DELIVERED, RTO or FLAGGED (Cancelled / Lost at the
 * courier: staff should look); {@code error}: why it could not be registered or applied, null when fine.
 */
public record PartnerStatus(String courier, String code, String text, String at, java.time.Instant checkedAt, String outcome,
                            String error) {
}
