package com.courier.modules.forwarding.shipway.domain;

/** Counts for the Shipway report header: rows, accepted by Shipway, with an error, and what Shipway's status did. */
public record ShipwayReportTotals(long total, long pushed, long errors, long delivered, long rto, long flagged) {
}
