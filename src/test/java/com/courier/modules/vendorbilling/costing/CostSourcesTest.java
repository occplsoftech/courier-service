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
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.customerportal.rates.domain.PortalBooking;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUser;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUserRepository;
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
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    private final PortalBookingRepository portalBookings = mock(PortalBookingRepository.class);
    private final PartnerDeliveryUserRepository partnerUsers = mock(PartnerDeliveryUserRepository.class);
    private final CostSources sources = new CostSources(manifests, shipments, assignments, pickups, branches, history, portalBookings,
            partnerUsers);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(branches.findByIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(assignments.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(history.findAllByShipmentIdWithinCompany(any(), any())).thenReturn(List.of());
        when(portalBookings.findByProviderRef(any(), any(), any())).thenReturn(Optional.empty());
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

    /** A delivery (1 Dec in India) by a user linked to a partner from that day. */
    private DeliveryAssignment byUser(Shipment s, UUID coLoader, UUID vendor, LocalDate from) {
        DeliveryAssignment a = new DeliveryAssignment();
        a.setDeliveryUserId(UUID.randomUUID());
        a.setDeliveredAt(LATE);
        when(assignments.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));
        PartnerDeliveryUser u = new PartnerDeliveryUser();
        u.setUserId(a.getDeliveryUserId());
        u.setCoLoaderId(coLoader);
        u.setVendorBranchId(vendor);
        u.setFromDate(from);
        when(partnerUsers.findByUser(COMPANY, a.getDeliveryUserId())).thenReturn(Optional.of(u));
        return a;
    }

    @Test
    void aDeliveryByAUserOfACoLoaderOrVendorIsThatPartnersWork() {
        UUID partner = UUID.randomUUID();
        Shipment s = shipment("AWB1");
        byUser(s, partner, null, LocalDate.of(2026, 12, 1));
        CostWork w = sources.load(CostSourceType.DELIVERY, s.getId()).orElseThrow();
        assertThat(w.role()).isEqualTo(PartnerRole.CO_LOADER);
        assertThat(w.coLoaderId()).isEqualTo(partner);

        Shipment v = shipment("AWB2");
        byUser(v, null, partner, LocalDate.of(2026, 12, 1));
        CostWork x = sources.load(CostSourceType.DELIVERY, v.getId()).orElseThrow();
        assertThat(x.role()).isEqualTo(PartnerRole.VENDOR);
        assertThat(x.vendorBranchId()).isEqualTo(partner);
    }

    @Test
    void aDeliveryBeforeTheUsersStartDateOrByStaffIsNotPartnerWork() {
        Shipment early = shipment("AWB1");
        byUser(early, UUID.randomUUID(), null, LocalDate.of(2026, 12, 2));
        assertThat(sources.load(CostSourceType.DELIVERY, early.getId())).isEmpty();

        Shipment staff = shipment("AWB2");
        DeliveryAssignment a = byUser(staff, UUID.randomUUID(), null, LocalDate.of(2026, 12, 1));
        when(partnerUsers.findByUser(COMPANY, a.getDeliveryUserId())).thenReturn(Optional.empty());
        assertThat(sources.load(CostSourceType.DELIVERY, staff.getId())).isEmpty();
    }

    @Test
    void theCoLoaderNamedOnTheDrsWinsOverTheUsersPartner() {
        Shipment s = shipment("AWB1");
        UUID named = UUID.randomUUID();
        byUser(s, UUID.randomUUID(), null, LocalDate.of(2026, 12, 1)).setCoLoaderId(named);
        assertThat(sources.load(CostSourceType.DELIVERY, s.getId()).orElseThrow().coLoaderId()).isEqualTo(named);
    }

    @Test
    void aReturnStartedFromALinkedUsersDrsIsThePartnersReturn() {
        Shipment s = shipment("AWB1");
        UUID coLoader = UUID.randomUUID();
        byUser(s, coLoader, null, LocalDate.of(2026, 12, 1));
        s.setRto(true);
        s.setRtoStartedAt(LATE);
        CostWork w = sources.load(CostSourceType.RTO, s.getId()).orElseThrow();
        assertThat(w.role()).isEqualTo(PartnerRole.CO_LOADER);
        assertThat(w.coLoaderId()).isEqualTo(coLoader);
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

    @Test
    void aReturnPickupIsTheReverseLegWhetherFlaggedOnTheShipmentOrFoundThroughThePortal() {
        Shipment s = shipment("AWB1");
        PickupRequest p = new PickupRequest();
        p.setId(UUID.randomUUID());
        p.setPdpBranchId(UUID.randomUUID());
        p.setShipmentId(s.getId());
        p.setPincode("400050");
        p.setPickupNo("PK-1");
        p.setPickedUpAt(LATE);
        when(pickups.findByIdWithinCompany(p.getId(), COMPANY)).thenReturn(Optional.of(p));

        PortalBooking ret = new PortalBooking();
        ret.setReturnOfBookingId(UUID.randomUUID());
        when(portalBookings.findByProviderRef(COMPANY, "OCCPL_NETWORK", "PK-1")).thenReturn(Optional.of(ret));
        assertThat(sources.load(CostSourceType.PICKUP, p.getId()).orElseThrow().leg()).isEqualTo(Leg.REVERSE_PICKUP);

        when(portalBookings.findByProviderRef(COMPANY, "OCCPL_NETWORK", "PK-1")).thenReturn(Optional.empty());
        assertThat(sources.load(CostSourceType.PICKUP, p.getId()).orElseThrow().leg()).isEqualTo(Leg.FIRST_MILE);
        s.setReturnPickup(true);
        assertThat(sources.load(CostSourceType.PICKUP, p.getId()).orElseThrow().leg()).isEqualTo(Leg.REVERSE_PICKUP);
    }

    private ShipmentStatusHistory row(UUID branch, ShipmentStatus status, Instant at, String remarks) {
        ShipmentStatusHistory h = new ShipmentStatusHistory();
        h.setBranchId(branch);
        h.setStatus(status);
        h.setChangedAt(at);
        h.setRemarks(remarks);
        return h;
    }

    private Shipment returning(Branch booking) {
        Shipment s = shipment("AWB7");
        s.setRto(true);
        s.setRtoStartedAt(LATE);
        s.setBookingBranchId(booking.getId());
        s.setPickupPincode("400002");
        return s;
    }

    @Test
    void anRtoStartedAtAPdpIsProvisionalVendorWorkOnTheDayItStarted() {
        Branch booking = branch("400001", BranchType.BRANCH);
        Branch pdp = branch("411001", BranchType.PICKUP_DELIVERY_PARTNER);
        Shipment s = returning(booking);
        when(history.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(
                row(pdp.getId(), ShipmentStatus.READY_FOR_MANIFEST, LATE, "Return to sender started: refused")));

        CostWork w = sources.load(CostSourceType.RTO, s.getId()).orElseThrow();

        assertThat(w.leg()).isEqualTo(Leg.RTO);
        assertThat(w.role()).isEqualTo(PartnerRole.VENDOR);
        assertThat(w.vendorBranchId()).isEqualTo(pdp.getId());
        assertThat(w.provisional()).isTrue();
        assertThat(w.cardDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(w.eventDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(w.originPincode()).isEqualTo("400002");
    }

    @Test
    void anRtoBecomesBillableOnTheDayTheBookingBranchScansItIn() {
        Branch booking = branch("400001", BranchType.BRANCH);
        Branch pdp = branch("411001", BranchType.PICKUP_DELIVERY_PARTNER);
        Shipment s = returning(booking);
        Instant back = Instant.parse("2026-12-04T06:00:00Z");
        when(history.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(
                row(booking.getId(), ShipmentStatus.IN_SCAN, LATE.minusSeconds(86400 * 3), "Booked here"),
                row(pdp.getId(), ShipmentStatus.READY_FOR_MANIFEST, LATE, "Return to sender started"),
                row(booking.getId(), ShipmentStatus.IN_SCAN, back, "Back at the booking branch, to be handed to the sender")));

        CostWork w = sources.load(CostSourceType.RTO, s.getId()).orElseThrow();

        assertThat(w.provisional()).isFalse();
        assertThat(w.eventDate()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(w.cardDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void anRtoOnACoLoadersDrsIsTheCoLoadersAndOneStartedAtOurOwnBranchIsNobodys() {
        Branch booking = branch("400001", BranchType.BRANCH);
        Shipment s = returning(booking);
        DeliveryAssignment a = new DeliveryAssignment();
        a.setCoLoaderId(UUID.randomUUID());
        when(assignments.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));
        CostWork w = sources.load(CostSourceType.RTO, s.getId()).orElseThrow();
        assertThat(w.role()).isEqualTo(PartnerRole.CO_LOADER);
        assertThat(w.coLoaderId()).isEqualTo(a.getCoLoaderId());

        Shipment own = returning(booking);
        Branch ours = branch("411001", BranchType.BRANCH);
        when(history.findAllByShipmentIdWithinCompany(own.getId(), COMPANY)).thenReturn(List.of(
                row(ours.getId(), ShipmentStatus.READY_FOR_MANIFEST, LATE, "Return to sender started")));
        assertThat(sources.load(CostSourceType.RTO, own.getId())).isEmpty();

        Shipment notReturning = shipment("AWB9");
        assertThat(sources.load(CostSourceType.RTO, notReturning.getId())).isEmpty();
    }
}
