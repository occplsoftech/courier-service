package com.courier.modules.shipment.application.event;

import java.util.UUID;

/**
 * A delivery boy was given shipments on a DRS by someone else: published once per new DRS (Assign to delivery) and
 * once per "add to DRS" batch, with the number of shipments that actually went out. Not published for the delivery
 * boy's own "Make my DRS" (he knows), nor when nothing was assigned. Consumed after commit by the push module, which
 * sends "New DRS assigned" to his phone.
 *
 * @param assignedBy who assigned it (null for system work)
 */
public record DrsAssigned(UUID companyId, UUID deliveryUserId, String drsNumber, int shipmentCount, UUID assignedBy) {
}
