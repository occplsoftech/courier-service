package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.application.DeliveryCollectionService.CollectionView;
import com.courier.modules.shipment.domain.DeliveryCollection;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * What the delivery person collects at the door and how the customer paid. {@code method} and {@code status} are
 * null until a way of paying is chosen; the QR is shown only while it can still be paid. {@code podPhotoRequired}:
 * the company's Shipment setting — the delivery person must upload the POD photo before marking Delivered.
 */
public record DeliveryCollectionResponse(BigDecimal amount, String kind, boolean onlineAvailable, String method,
                                         String status, String qrImageUrl, Instant qrCloseBy, BigDecimal paidAmount,
                                         Instant paidAt, String paymentId, boolean podPhotoRequired) {

    /** Without the company's POD setting (reads as not required). */
    public static DeliveryCollectionResponse of(CollectionView v) {
        return of(v, false);
    }

    public static DeliveryCollectionResponse of(CollectionView v, boolean podPhotoRequired) {
        DeliveryCollection c = v.collection();
        if (c == null) {
            return new DeliveryCollectionResponse(v.amount(), v.kind(), v.onlineAvailable(), null, null, null, null,
                    null, null, null, podPhotoRequired);
        }
        boolean open = !c.isPaid() && c.getQrImageUrl() != null && c.getQrCloseBy() != null
                && c.getQrCloseBy().isAfter(Instant.now());
        // Paid online for less than is due now (the charges rose): not done, the customer owes the difference.
        String status = !v.delivered() && c.paidShort(v.amount())
                ? DeliveryCollection.Status.PENDING.name() : c.getStatus().name();
        return new DeliveryCollectionResponse(v.amount(), v.kind(), v.onlineAvailable(), c.getMethod().name(),
                status, open ? c.getQrImageUrl() : null, c.getQrCloseBy(), c.getPaidAmount(),
                c.getPaidAt(), c.getGatewayPaymentId(), podPhotoRequired);
    }
}
