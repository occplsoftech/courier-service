package com.courier.modules.shipment.domain;

import java.util.List;

/**
 * A shipment's journey at the outside courier it was handed to, as the courier last reported it. Every field but
 * {@code scans} may be null. {@code withCourier}: the courier still has it, so {@code location} is where it is now.
 * The courier is never named, and its own tracking link is left out: this goes to the public page (owner, 2026-12-24).
 * Times are ISO instants when the courier's own format could be read, else as sent.
 */
public record PartnerTracking(String awb, String status, String statusAt, String location, String expectedOn,
                              boolean withCourier, List<Scan> scans) {

    /** One scan by the courier. */
    public record Scan(String at, String location, String status) {
    }
}
