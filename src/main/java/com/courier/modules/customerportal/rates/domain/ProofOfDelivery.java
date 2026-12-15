package com.courier.modules.customerportal.rates.domain;

import java.time.Instant;
import java.util.List;

/**
 * Proof of delivery of a booking: who received it and when, the latest photo and signature, and every POD file uploaded
 * (delivery photos, signature, proof photos, POD and proof documents) as short-lived links, newest first.
 * {@code photoPending} is kept for older portal builds and is always false.
 */
public record ProofOfDelivery(String shipmentNumber, String trackingNumber, String deliveredTo, Instant deliveredAt, String photoUrl,
                              String signatureUrl, boolean photoPending, List<File> files) {

    public ProofOfDelivery(String shipmentNumber, String trackingNumber, String deliveredTo, Instant deliveredAt, String photoUrl,
                           String signatureUrl, boolean photoPending) {
        this(shipmentNumber, trackingNumber, deliveredTo, deliveredAt, photoUrl, signatureUrl, photoPending, List.of());
    }

    /** One uploaded file: kind PHOTO, SIGNATURE, PROOF or POD; a label to show; a short-lived link; PDF or image; when taken. */
    public record File(String kind, String label, String url, boolean pdf, Instant at) {
    }

    /** From the shipment module's answer. */
    public static ProofOfDelivery of(com.courier.modules.shipment.application.ShipmentPortalQueries.Pod p) {
        return new ProofOfDelivery(p.shipmentNumber(), p.trackingNumber(), p.deliveredTo(), p.deliveredAt(), p.photoUrl(),
                p.signatureUrl(), p.photoPending(),
                p.files() == null ? List.of() : p.files().stream().map(f -> new File(f.kind(), f.label(), f.url(), f.pdf(), f.at())).toList());
    }
}
