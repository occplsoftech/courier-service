package com.courier.modules.shipment.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Public tracking: status for anyone; names, addresses, phones, POD and proof photos only after the phone check. */
class PublicTrackingPodTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final Instant DELIVERED = Instant.parse("2026-11-26T06:30:00Z");

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentAssetRepository assets = mock(ShipmentAssetRepository.class);
    private final PodVerificationRepository verifications = mock(PodVerificationRepository.class);
    private final DeliveryAssignmentRepository deliveries = mock(DeliveryAssignmentRepository.class);
    private final FileStoragePort storage = mock(FileStoragePort.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final PublicTrackVerificationLimiter limiter = mock(PublicTrackVerificationLimiter.class);
    private final Shipment shipment = mock(Shipment.class);
    private PublicTrackingServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PublicTrackingServiceImpl(shipments,
                mock(com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository.class), assets, verifications,
                mock(com.courier.modules.support.domain.TicketRepository.class),
                mock(com.courier.modules.support.domain.TicketCategoryRepository.class),
                mock(com.courier.modules.support.domain.TicketStatusHistoryRepository.class),
                mock(com.courier.modules.support.domain.CompanyTicketSequenceRepository.class),
                branches, mock(com.courier.modules.company.domain.CompanyRepository.class), storage,
                limiter, Optional.empty());
        service.setDeliveryAssignments(deliveries);

        when(shipment.getId()).thenReturn(SHIPMENT);
        when(shipment.getCompanyId()).thenReturn(COMPANY);
        when(shipment.getShipmentNumber()).thenReturn("SHP-1");
        when(shipment.getReceiverContact()).thenReturn("9876543210");
        when(shipment.getStatus()).thenReturn(ShipmentStatus.DELIVERED);
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("AWB1")).thenReturn(List.of(shipment));
        when(storage.presignGet(anyString(), any())).thenAnswer(i -> i.getArgument(0) + "?signed");

        ShipmentAsset photo = mock(ShipmentAsset.class);
        when(photo.getAssetType()).thenReturn(ShipmentAssetType.POD);
        when(photo.getKind()).thenReturn("PHOTO");
        when(photo.getAssetUrl()).thenReturn("s3://pod/photo.jpg");
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(photo));
        when(verifications.findLatestByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("a delivery saved from Delivery Updation shows its photo, delivered time and receiver")
    void deliveryUpdationPhotoShown() {
        DeliveryAssignment a = delivered("Ramesh", "Security");
        when(deliveries.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(a));

        var pod = service.verifyAndGetDetail("AWB1", "3210").pod();

        assertThat(pod).isNotNull();
        assertThat(pod.photoUrl()).isEqualTo("s3://pod/photo.jpg?signed");
        assertThat(pod.deliveredAt()).isEqualTo(DELIVERED);
        assertThat(pod.receivedBy()).isEqualTo("Ramesh (Security)");
    }

    @Test
    @DisplayName("a capture POD Review approved is shown as before")
    void reviewedPassShown() {
        PodVerification v = mock(PodVerification.class);
        when(v.getVerificationStatus()).thenReturn(PodVerificationStatus.PASS);
        when(v.getDeliveredBy()).thenReturn("Suresh");
        when(v.getVerifiedAt()).thenReturn(DELIVERED);
        when(verifications.findLatestByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(v));

        var pod = service.verifyAndGetDetail("AWB1", "3210").pod();

        assertThat(pod.photoUrl()).isEqualTo("s3://pod/photo.jpg?signed");
        assertThat(pod.deliveredBy()).isEqualTo("Suresh");
    }

    @Test
    @DisplayName("after the phone check the POD photo is shown even while POD Review holds it")
    void heldPodPhotoShownAfterCheck() {
        PodVerification v = mock(PodVerification.class);
        when(v.getVerificationStatus()).thenReturn(PodVerificationStatus.PENDING);
        when(verifications.findLatestByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(v));
        DeliveryAssignment a = delivered("Ramesh", null);
        when(deliveries.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(a));

        var pod = service.verifyAndGetDetail("AWB1", "3210").pod();

        assertThat(pod.photoUrl()).isEqualTo("s3://pod/photo.jpg?signed");
        assertThat(pod.deliveredAt()).isEqualTo(DELIVERED);
        assertThat(pod.receivedBy()).isEqualTo("Ramesh");
    }

    @Test
    @DisplayName("after the phone check every proof photo is shown, newest first")
    void proofPhotosShownAfterCheck() {
        ShipmentAsset photo = asset("PHOTO", "s3://pod/photo.jpg", null);
        ShipmentAsset newer = asset("PROOF", "s3://pod/proof-2.jpg", Instant.parse("2026-11-26T06:29:00Z"));
        ShipmentAsset older = asset("PROOF", "s3://pod/proof-1.jpg", Instant.parse("2026-11-25T06:29:00Z"));
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(newer, photo, older));

        var pod = service.verifyAndGetDetail("AWB1", "3210").pod();

        assertThat(pod.proofPhotos()).extracting(p -> p.url())
                .containsExactly("s3://pod/proof-2.jpg?signed", "s3://pod/proof-1.jpg?signed");
        assertThat(pod.proofPhotos().get(0).capturedAt()).isEqualTo(Instant.parse("2026-11-26T06:29:00Z"));
    }

    @Test
    @DisplayName("after the phone check proof photos from a failed attempt are shown before delivery")
    void proofPhotosBeforeDelivery() {
        when(shipment.getStatus()).thenReturn(ShipmentStatus.OUT_FOR_DELIVERY);
        ShipmentAsset proof = asset("PROOF", "s3://pod/proof-1.jpg", null);
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(proof));

        var pod = service.verifyAndGetDetail("AWB1", "3210").pod();

        assertThat(pod.photoUrl()).isNull();
        assertThat(pod.proofPhotos()).extracting(p -> p.url()).containsExactly("s3://pod/proof-1.jpg?signed");
    }

    @Test
    @DisplayName("no POD block when there is nothing to show")
    void noPod() {
        when(shipment.getStatus()).thenReturn(ShipmentStatus.OUT_FOR_DELIVERY);
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of());

        assertThat(service.verifyAndGetDetail("AWB1", "3210").pod()).isNull();
    }

    @Test
    @DisplayName("tracking without the phone check gives status and current branch, and nothing personal")
    void openTrackingHasNothingPersonal() throws Exception {
        people();
        UUID branchId = UUID.randomUUID();
        when(shipment.getCurrentLocationId()).thenReturn(branchId);
        Branch branch = mock(Branch.class);
        when(branch.getBranchName()).thenReturn("Pune Hub");
        when(branch.getCity()).thenReturn("Pune");
        when(branches.findByIdWithinCompany(branchId, COMPANY)).thenReturn(Optional.of(branch));
        DeliveryAssignment a = delivered("Ramesh", "Security");
        when(deliveries.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(a));
        ShipmentAsset photo = asset("PHOTO", "s3://pod/photo.jpg", null);
        ShipmentAsset proof = asset("PROOF", "s3://pod/proof-1.jpg", null);
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(proof, photo));

        var open = service.track("AWB1");

        assertThat(open.status()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(open.currentLocation()).isEqualTo("Pune Hub, Pune");
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(open);
        assertThat(json).doesNotContain("Pioneer Surgicals", "Shaniwar Peth", "9000000001",
                "Udhir Kadam", "Deccan Gymkhana", "9876543210", "Ramesh", "s3://");
        verify(storage, never()).presignGet(anyString(), any());
    }

    @Test
    @DisplayName("open details give sender, receiver and every POD photo with no phone check, plus the receiver's phone and pincode but not the sender's phone or tickets")
    void openDetailsNeedNoPhoneCheck() {
        people();
        DeliveryAssignment a = delivered("Ramesh", "Security");
        when(deliveries.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(a));
        ShipmentAsset photo = asset("PHOTO", "s3://pod/photo.jpg", null);
        ShipmentAsset proof = asset("PROOF", "s3://pod/proof-1.jpg", null);
        when(assets.findAllByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(List.of(proof, photo));

        var d = service.getOpenDetail("AWB1");

        assertThat(d.senderName()).isEqualTo("Pioneer Surgicals");
        assertThat(d.receiverAddress()).isEqualTo("Deccan Gymkhana, Pune");
        assertThat(d.senderContact()).isNull();
        assertThat(d.receiverContact()).isEqualTo("9876543210");
        assertThat(d.receiverPincode()).isEqualTo("411004");
        assertThat(d.pod().photoUrl()).isEqualTo("s3://pod/photo.jpg?signed");
        assertThat(d.pod().receivedBy()).isEqualTo("Ramesh (Security)");
        assertThat(d.pod().proofPhotos()).extracting(p -> p.url()).containsExactly("s3://pod/proof-1.jpg?signed");
        assertThat(d.tickets()).isEmpty();
        verify(limiter, never()).checkAllowed(anyString());
    }

    @Test
    @DisplayName("the phone check unlocks sender and receiver; wrong digits unlock nothing and are counted")
    void phoneCheck() {
        people();

        var who = service.verifyAndGetDetail("AWB1", "3210");
        assertThat(who.senderName()).isEqualTo("Pioneer Surgicals");
        assertThat(who.senderContact()).isEqualTo("9000000001");
        assertThat(who.receiverContact()).isEqualTo("9876543210");
        assertThat(who.receiverAddress()).isEqualTo("Deccan Gymkhana, Pune");

        assertThatThrownBy(() -> service.verifyAndGetDetail("AWB1", "0000")).isInstanceOf(BusinessRuleException.class);
        verify(limiter).recordFailure("SHP-1");
    }

    @Test
    @DisplayName("the 9999999999 placeholder (no number) never passes the phone check")
    void placeholderNeverPasses() {
        when(shipment.getReceiverContact()).thenReturn("+91 99999 99999");

        assertThatThrownBy(() -> service.verifyAndGetDetail("AWB1", "9999")).isInstanceOf(BusinessRuleException.class);
    }

    private void people() {
        when(shipment.getSenderName()).thenReturn("Pioneer Surgicals");
        when(shipment.getSenderAddress()).thenReturn("Shaniwar Peth, Pune");
        when(shipment.getSenderContact()).thenReturn("9000000001");
        when(shipment.getReceiverName()).thenReturn("Udhir Kadam");
        when(shipment.getReceiverAddress()).thenReturn("Deccan Gymkhana, Pune");
        when(shipment.getDeliveryPincode()).thenReturn("411004");
    }

    private static ShipmentAsset asset(String kind, String url, Instant capturedAt) {
        ShipmentAsset a = mock(ShipmentAsset.class);
        when(a.getAssetType()).thenReturn(ShipmentAssetType.POD);
        when(a.getKind()).thenReturn(kind);
        when(a.getAssetUrl()).thenReturn(url);
        when(a.getCapturedAt()).thenReturn(capturedAt);
        return a;
    }

    private static DeliveryAssignment delivered(String receiver, String relation) {
        DeliveryAssignment a = mock(DeliveryAssignment.class);
        when(a.getStatus()).thenReturn(DeliveryAssignmentStatus.DELIVERED);
        when(a.getDeliveredAt()).thenReturn(DELIVERED);
        when(a.getReceiverName()).thenReturn(receiver);
        when(a.getReceiverRelation()).thenReturn(relation);
        return a;
    }
}
