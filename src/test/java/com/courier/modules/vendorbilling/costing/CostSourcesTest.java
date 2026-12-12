package com.courier.modules.vendorbilling.costing;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CostSourcesTest {

    private static final UUID COMPANY = UUID.randomUUID();
    /** 20:00 UTC on 30 Nov is 1:30 am on 1 Dec in India. */
    private static final Instant LATE = Instant.parse("2026-11-30T20:00:00Z");

    private final ManifestRepository manifests = mock(ManifestRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    private final PickupRequestRepository pickups = mock(PickupRequestRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CostSources sources = new CostSources(manifests, shipments, assignments, pickups, branches);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(branches.findByIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(assignments.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private Shipment shipment(String awb) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber(awb);
        s.setDeliveryPincode("411001");
        when(shipments.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    private Branch branch(String pin, BranchType type) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setPostalCode(pin);
        b.setBranchType(type);
        when(branches.findByIdWithinCompany(b.getId(), COMPANY)).thenReturn(Optional.of(b));
        return b;
    }

    private Manifest manifest(UUID coLoader, Instant dispatchedAt) {
        Manifest m = new Manifest();
        m.setId(UUID.randomUUID());
        m.setManifestNumber("M-9");
        m.setForwardingNumber(" 77 ");
        m.setCoLoaderId(coLoader);
        m.setDispatchedAt(dispatchedAt);
        when(manifests.findByIdWithinCompany(m.getId(), COMPANY)).thenReturn(Optional.of(m));
        return m;
    }

    @Test
    void aCoLoaderManifestIsLinehaulToItsDeliveryBranchOnTheIndianDay() {
        UUID coLoader = UUID.randomUUID();
        Manifest m = manifest(coLoader, LATE);
        m.setBookingBranchId(branch("400001", BranchType.BRANCH).getId());
        m.setDeliveryBranchId(branch("411045", BranchType.BRANCH).getId());
        Shipment b = shipment("AWB2");
        Shipment a = shipment("AWB1");
        when(shipments.findAllByCompanyIdAndManifestIdIn(COMPANY, List.of(m.getId()))).thenReturn(List.of(b, a));

        CostWork w = sources.load(CostSourceType.MANIFEST_DISPATCH, m.getId()).orElseThrow();

        assertThat(w.leg()).isEqualTo(Leg.LINEHAUL);
        assertThat(w.role()).isEqualTo(PartnerRole.CO_LOADER);
        assertThat(w.coLoaderId()).isEqualTo(coLoader);
        assertThat(w.eventDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(w.manifestRef()).isEqualTo("M-9 / LR 77");
        assertThat(w.destPincode()).isEqualTo("411045");
        assertThat(w.originPincode()).isEqualTo("400001");
        assertThat(w.shipments()).extracting(Shipment::getShipmentNumber).containsExactly("AWB1", "AWB2");
    }

    @Test
    void aDirectDeliveryManifestGoesToTheFirstShipmentsPincode() {
        Manifest m = manifest(UUID.randomUUID(), LATE);
        Shipment a = shipment("AWB1");
        when(shipments.findAllByCompanyIdAndManifestIdIn(COMPANY, List.of(m.getId()))).thenReturn(List.of(a));
        assertThat(sources.load(CostSourceType.MANIFEST_DISPATCH, m.getId()).orElseThrow().destPincode()).isEqualTo("411001");
    }

    @Test
    void manifestsWithoutACoLoaderOrNotDispatchedAreNotPricedHere() {
        Manifest own = manifest(null, LATE);
        Manifest notYet = manifest(UUID.randomUUID(), null);
        assertThat(sources.load(CostSourceType.MANIFEST_DISPATCH, own.getId())).isEmpty();
        assertThat(sources.load(CostSourceType.MANIFEST_DISPATCH, notYet.getId())).isEmpty();
    }

    @Test
    void aDeliveryIsLastMileForTheVendorOnTheDrs() {
        Shipment s = shipment("AWB1");
        s.setPickupPincode("400002");
        DeliveryAssignment a = new DeliveryAssignment();
        UUID vendor = UUID.randomUUID();
        a.setVendorBranchId(vendor);
        a.setCoLoaderId(UUID.randomUUID());
        a.setDeliveredAt(LATE);
        when(assignments.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));

        CostWork w = sources.load(CostSourceType.DELIVERY, s.getId()).orElseThrow();

        assertThat(w.leg()).isEqualTo(Leg.LAST_MILE);
        assertThat(w.role()).isEqualTo(PartnerRole.VENDOR);
        assertThat(w.vendorBranchId()).isEqualTo(vendor);
        assertThat(w.coLoaderId()).isNull();
        assertThat(w.originPincode()).isEqualTo("400002");
        assertThat(w.eventDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void aDeliveryByAPdpBranchIsVendorWorkAndByOurOwnBranchIsNothing() {
        Shipment byPdp = shipment("AWB1");
        byPdp.setDeliveryBranchId(branch("411001", BranchType.PICKUP_DELIVERY_PARTNER).getId());
        Shipment byUs = shipment("AWB2");
        byUs.setDeliveryBranchId(branch("411001", BranchType.BRANCH).getId());

        assertThat(sources.load(CostSourceType.DELIVERY, byPdp.getId()).orElseThrow().vendorBranchId())
                .isEqualTo(byPdp.getDeliveryBranchId());
        assertThat(sources.load(CostSourceType.DELIVERY, byUs.getId())).isEmpty();
    }

    @Test
    void aPdpPickupIsFirstMileToThePickupPincodeAndASelfDropIsNothing() {
        Shipment s = shipment("AWB1");
        PickupRequest p = new PickupRequest();
        p.setId(UUID.randomUUID());
        p.setPdpBranchId(UUID.randomUUID());
        p.setShipmentId(s.getId());
        p.setPincode("400050");
        p.setPickedUpAt(LATE);
        when(pickups.findByIdWithinCompany(p.getId(), COMPANY)).thenReturn(Optional.of(p));

        CostWork w = sources.load(CostSourceType.PICKUP, p.getId()).orElseThrow();
        assertThat(w.leg()).isEqualTo(Leg.FIRST_MILE);
        assertThat(w.vendorBranchId()).isEqualTo(p.getPdpBranchId());
        assertThat(w.destPincode()).isEqualTo("400050");

        p.setSelfDrop(true);
        assertThat(sources.load(CostSourceType.PICKUP, p.getId())).isEmpty();
    }
}
