package com.courier.modules.shipment.application;

import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.BranchLookupPort;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipmentPortalQueriesPodTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final DeliveryAssignmentRepository deliveries = mock(DeliveryAssignmentRepository.class);
    private final ShipmentAssetRepository assets = mock(ShipmentAssetRepository.class);
    private final PodVerificationRepository pods = mock(PodVerificationRepository.class);
    private final FileStoragePort files = mock(FileStoragePort.class);
    private final ShipmentPortalQueries queries = new ShipmentPortalQueries(shipments, mock(ShipmentStatusHistoryRepository.class),
            mock(BranchLookupPort.class), deliveries, assets, pods, files);
    private Shipment shipment;
    private final Instant deliveredAt = Instant.parse("2026-11-06T09:30:00Z");

    @BeforeEach
    void setUp() {
        shipment = Shipment.builder().shipmentNumber("PUN-000001").trackingNumber("2611").status(ShipmentStatus.DELIVERED).build();
        shipment.setId(UUID.randomUUID());
        when(shipments.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        DeliveryAssignment a = mock(DeliveryAssignment.class);
        when(a.getReceiverName()).thenReturn("Ravi");
        when(a.getDeliveredAt()).thenReturn(deliveredAt);
        when(deliveries.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(a));
        ShipmentAsset photo = ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("PHOTO").assetUrl("s3://pod/photo.jpg").build();
        when(assets.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(photo));
        when(files.presignGet(eq("s3://pod/photo.jpg"), any())).thenReturn("https://signed/photo.jpg");
    }

    private void pod(PodVerificationStatus status) {
        PodVerification v = mock(PodVerification.class);
        when(v.getVerificationStatus()).thenReturn(status);
        when(pods.findLatestByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(v));
    }

    @Test
    @DisplayName("a delivered shipment gives who, when, the photo and every POD file, without waiting for POD approval")
    void podWithoutApproval() {
        pod(PodVerificationStatus.PENDING);

        var p = queries.proofOfDelivery(COMPANY, shipment.getId()).orElseThrow();

        assertThat(p.deliveredTo()).isEqualTo("Ravi");
        assertThat(p.deliveredAt()).isEqualTo(deliveredAt);
        assertThat(p.photoUrl()).isEqualTo("https://signed/photo.jpg");
        assertThat(p.signatureUrl()).isNull();
        assertThat(p.photoPending()).isFalse();
        assertThat(p.files()).singleElement().satisfies(f -> {
            assertThat(f.kind()).isEqualTo("PHOTO");
            assertThat(f.url()).isEqualTo("https://signed/photo.jpg");
            assertThat(f.pdf()).isFalse();
        });
    }

    @Test
    @DisplayName("signature, proof photos and attached POD/proof documents are all listed, newest first, with labels")
    void allFiles() {
        Instant taken = Instant.parse("2026-11-06T09:25:00Z");
        List<ShipmentAsset> all = List.of(
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("ATT_PROOF").assetUrl("s3://pod/att-proof.pdf").build(),
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("ATT_POD").assetUrl("s3://pod/att-pod.jpg").build(),
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("PROOF").assetUrl("s3://pod/proof.jpg").capturedAt(taken).build(),
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("SIGNATURE").assetUrl("s3://pod/sign.png").build(),
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("PHOTO").assetUrl("s3://pod/photo.jpg").build(),
                ShipmentAsset.builder().assetType(ShipmentAssetType.BOOKING).kind("PHOTO").assetUrl("s3://booking/parcel.jpg").build());
        when(assets.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(all);
        when(files.presignGet(any(), any())).thenAnswer(i -> "https://signed/" + i.getArgument(0, String.class).substring(5));
        when(files.presignDownload(any(), any(), any())).thenAnswer(i -> "https://download/" + i.getArgument(2, String.class));

        var p = queries.proofOfDelivery(COMPANY, shipment.getId()).orElseThrow();

        assertThat(p.files()).extracting(f -> f.kind() + ":" + f.label())
                .containsExactly("PROOF:Proof document", "POD:POD document", "PROOF:Proof photo", "SIGNATURE:Receiver's signature",
                        "PHOTO:Delivery photo");
        assertThat(p.files().get(0).pdf()).isTrue();
        assertThat(p.files()).extracting(f -> f.filename())
                .containsExactly("POD-2611-5.pdf", "POD-2611-4.jpg", "POD-2611-3.jpg", "POD-2611-2.png", "POD-2611-1.jpg");
        assertThat(p.files().get(0).downloadUrl()).isEqualTo("https://download/POD-2611-5.pdf");
        assertThat(p.files().get(2).at()).isEqualTo(taken);
        assertThat(p.signatureUrl()).isEqualTo("https://signed/pod/sign.png");
    }

    @Test
    @DisplayName("proof photos of an attempt show before delivery too")
    void proofBeforeDelivery() {
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        when(assets.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind("PROOF").assetUrl("s3://pod/proof.jpg").build()));

        var p = queries.proofOfDelivery(COMPANY, shipment.getId()).orElseThrow();

        assertThat(p.files()).hasSize(1);
        assertThat(p.photoUrl()).isNull();
    }

    @Test
    @DisplayName("nothing while the shipment is not delivered and has no POD file")
    void notDeliveredYet() {
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        when(assets.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of());
        assertThat(queries.proofOfDelivery(COMPANY, shipment.getId())).isEmpty();
    }
}
