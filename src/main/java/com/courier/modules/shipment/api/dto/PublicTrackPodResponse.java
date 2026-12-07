package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * Proof of delivery for the public tracking page — only on the verified detail view
 * ({@code POST /track/{number}/verify}), never on {@code GET /track/{number}}. {@code photoUrl}
 * and {@code signatureUrl} are short-lived presigned S3 links (see {@code
 * FileStoragePort#presignGet}), never the permanent unsigned URL the authenticated POD
 * endpoints return — a link handed to an unauthenticated caller must not work forever.
 * The photo and signature are the latest ones, whatever their POD Review status.
 * {@code receivedBy} is the receiver as recorded on delivery ("Ramesh (Security)"), set only
 * on the Delivery Updation path. {@code proofPhotos} are every delivery proof photo (all attempts, newest
 * first), also as presigned links.
 */
@Schema(name = "PublicTrackPodResponse")
public record PublicTrackPodResponse(
        String photoUrl,
        String signatureUrl,
        String deliveredBy,
        Instant deliveredAt,
        String receivedBy,
        List<PublicTrackProofPhotoResponse> proofPhotos
) {
    /** Without proof photos. */
    public PublicTrackPodResponse(String photoUrl, String signatureUrl, String deliveredBy, Instant deliveredAt, String receivedBy) {
        this(photoUrl, signatureUrl, deliveredBy, deliveredAt, receivedBy, List.of());
    }

    /** The same proof of delivery with these proof photos. */
    public PublicTrackPodResponse withProofPhotos(List<PublicTrackProofPhotoResponse> photos) {
        return new PublicTrackPodResponse(photoUrl, signatureUrl, deliveredBy, deliveredAt, receivedBy, photos);
    }
}
