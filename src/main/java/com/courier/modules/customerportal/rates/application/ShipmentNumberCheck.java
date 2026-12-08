package com.courier.modules.customerportal.rates.application;

import java.util.Optional;
import java.util.UUID;

/**
 * Asked by the bulk-booking preview, before anything is booked: would an OCCPL Network booking from this pickup pincode get its
 * shipment number now, or only become a pickup request that the branch numbers when it collects the parcel? Answered by
 * {@code OccplNetworkAdapter}, which makes that same decision when booking.
 */
public interface ShipmentNumberCheck {

    /**
     * @param paymentMode the sheet's payment mode (PREPAID, COD, TOPAY, CREDIT or TBB)
     * @return why no shipment number would be issued now; empty when it would
     */
    Optional<String> whyNoShipmentNumber(UUID companyId, UUID customerId, String pickupPincode, String paymentMode,
                                         String serviceCode);
}
