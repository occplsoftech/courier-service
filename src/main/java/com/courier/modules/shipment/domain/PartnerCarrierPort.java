package com.courier.modules.shipment.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A partner carrier's price for a booking to a PIN code our own network does not serve. Owned by this module; implemented in
 * {@code modules/forwarding}, which asks the couriers.
 */
public interface PartnerCarrierPort {

    /** What is being booked: it must be what the carrier priced. {@code codAmount} null when nothing is collected. */
    record Booking(UUID branchId, String deliveryPincode, UUID areaId, UUID customerId, BigDecimal weightKg, BigDecimal volumeCm3,
                   int pieces, BigDecimal codAmount) {
    }

    /** {@code freight}: what the customer pays before GST. {@code city}: the PIN code's city. */
    record Carrier(UUID quoteId, String providerCode, String providerName, String serviceCode, String serviceName,
                   Integer etaMaxDays, BigDecimal freight, String city) {
    }

    /** @throws com.courier.shared.exception.BusinessRuleException the quote is unknown, expired, or was for other parcels */
    Carrier require(UUID quoteId, Booking booking);

    /** The quote was booked: it is kept with the shipment. */
    void booked(UUID quoteId);
}
