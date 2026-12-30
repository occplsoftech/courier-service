package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.domain.Specification;

import java.util.List;

/** Report totals over every shipment a filter matches, added up by the database instead of from loaded shipments. */
public interface ShipmentTotalsQueries {

    List<ShipmentTotals> totalsOf(Specification<Shipment> filter);

    List<ShipmentTotals.Pieces> piecesOf(Specification<Shipment> filter);
}
