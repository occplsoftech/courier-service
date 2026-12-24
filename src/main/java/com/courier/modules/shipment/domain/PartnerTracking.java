package com.courier.modules.shipment.domain;

import java.util.List;

/**
 * A shipment's journey at the outside courier it was handed to, as the courier last reported it. Every field but
 * {@code scans} may be null. {@code withCourier}: the courier still has it, so {@code location} is where it is now.
 * Times are ISO instants when the courier's own format could be read, else as sent.
 */
public record PartnerTracking(String courier, String awb, String status, String statusAt, String location, String expectedOn,
                              String trackingUrl, boolean withCourier, List<Scan> scans) {

    /** One scan by the courier. */
    public record Scan(String at, String location, String status) {
    }
}
