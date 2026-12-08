package com.courier.modules.finance.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * A shipment's counter payment, as a cash handover sees it (V236): a handover may name a shipment whose payment is
 * still pending, and approving the handover turns that payment PAID. Finance asks; the shipment module answers
 * ({@code shipment.infrastructure.ShipmentPaymentDirectory}). No authorisation here: the handover service has
 * already decided what the caller may do.
 */
public interface ShipmentPaymentPort {

    /**
     * @param shipmentNumber the shipment's number as stored
     * @param branchId       the branch that booked it
     * @param amount         what the customer has to pay
     * @param pending        true while the payment is not received
     * @param cancelled      true when the shipment is cancelled
     */
    record Due(String shipmentNumber, UUID branchId, BigDecimal amount, boolean pending, boolean cancelled) {
    }

    /** The counter payment of the company's shipment with this number; empty when there is none. */
    Optional<Due> find(UUID companyId, String shipmentNumber);

    /** Turns the pending payment PAID, settled by this handover. A payment already paid is left alone. */
    void settle(UUID companyId, String shipmentNumber, UUID handoverId, BigDecimal amount);

    /** The handover that settled it was voided: the payment is pending again. Any other payment is left alone. */
    void unsettle(UUID companyId, String shipmentNumber, UUID handoverId);
}
