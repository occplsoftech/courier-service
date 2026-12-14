package com.courier.modules.shipment.domain;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** The partner status of shipments handed to co-loaders (implemented by the Shipway module), for the current company. */
public interface PartnerStatusPort {

    /** Only shipments that are tracked appear in the map. */
    Map<UUID, PartnerStatus> forShipments(Collection<UUID> shipmentIds);
}
