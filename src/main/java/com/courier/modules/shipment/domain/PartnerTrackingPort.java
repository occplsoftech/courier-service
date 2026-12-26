package com.courier.modules.shipment.domain;

import java.util.Optional;
import java.util.UUID;

/** The courier's journey of one shipment (implemented by the Shipway module). Takes the company: public tracking has none bound. */
public interface PartnerTrackingPort {

    /** Empty unless the shipment was registered with a courier that has or had it. */
    Optional<PartnerTracking> forShipment(UUID companyId, UUID shipmentId, ShipmentStatus status);
}
