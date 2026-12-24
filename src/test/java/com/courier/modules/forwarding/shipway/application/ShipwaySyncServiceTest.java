package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.integrations.domain.CourierIntegration;
import com.courier.modules.customerportal.integrations.domain.CourierIntegrationRepository;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.PushOrder;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.PushResult;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Track;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayException;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.ForwardedRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipwaySyncServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CO_LOADER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00Z");
    private static final ShipwayAccount ACCOUNT = new ShipwayAccount(true, "ops", "KEY");

    @Mock private CourierCredentials credentials;
    @Mock private CourierIntegrationRepository integrations;
    @Mock private ShipwayClient client;
    @Mock private ShipwayTrackingRepository trackings;
    @Mock private DeliveryAssignmentRepository assignments;
    @Mock private CoLoaderRepository coLoaders;
    @Mock private BranchRepository branches;
    @Mock private CompanyRepository companies;
    @Mock private ShipwayStatusApplier applier;
    @Mock private com.courier.modules.forwarding.shipway.domain.ShipwayUserCourierRepository userCouriers;
    @Mock private com.courier.modules.auth.domain.UserRepository users;

    private ShipwaySyncService service;
    private final List<ShipwayTracking> rows = new ArrayList<>();
    private CoLoader bluedart;

    @BeforeEach
    void setUp() {
        service = new ShipwaySyncService(credentials, integrations, client, trackings, assignments, coLoaders, branches,
                companies, applier, userCouriers, users);
        when(credentials.shipway(COMPANY)).thenReturn(ACCOUNT);
        bluedart = new CoLoader();
        bluedart.setId(CO_LOADER);
        bluedart.setName("BLUEDART");
        bluedart.setShipwayCarrierId(3);
        bluedart.setShipwayCarrierName("Bluedart");
        when(coLoaders.list(COMPANY, true)).thenReturn(List.of(bluedart));
        when(client.carriers(ACCOUNT)).thenReturn(List.of(new ShipwayClient.Carrier(3, "Bluedart"),
                new ShipwayClient.Carrier(23, "Trackon")));
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of());
        when(userCouriers.findAllWithinCompany(COMPANY)).thenReturn(List.of());
        Branch branch = new Branch();
        branch.setMobile("02012345678");
        branch.setEmail("pune@occpl.test");
        when(branches.findByIdWithinCompany(BRANCH, COMPANY)).thenReturn(Optional.of(branch));
        Company company = new Company();
        company.setCompanyName("OCCPL Logistics Private Limited Pune Head Office");
        company.setMobile("09999999999");
        company.setEmail("office@occpl.test");
        when(companies.findById(COMPANY)).thenReturn(Optional.of(company));
        when(trackings.findByShipmentIds(eq(COMPANY), anyCollection())).thenAnswer(i -> rows.stream()
                .filter(r -> ((java.util.Collection<?>) i.getArgument(1)).contains(r.getShipmentId())).toList());
        when(trackings.findOpen(COMPANY)).thenAnswer(i -> rows.stream().filter(r -> r.getStoppedReason() == null).toList());
        when(trackings.save(any(ShipwayTracking.class))).thenAnswer(i -> {
            ShipwayTracking t = i.getArgument(0);
            if (!rows.contains(t)) rows.add(t);
            return t;
        });
        when(trackings.findDue(eq(COMPANY), any(), any())).thenReturn(List.of());
        when(client.push(any(), anyList())).thenAnswer(i -> ((List<PushOrder>) i.getArgument(1)).stream()
                .map(o -> new PushResult(o.orderId(), true, "Shipment inserted successfully.")).toList());
    }

    private ForwardedRow row(UUID shipmentId, String number, String awb) {
        return new ForwardedRow(shipmentId, number, awb, CO_LOADER, BRANCH, "DRS000123", "Asha Patil", "9876543210");
    }

    private ShipwayTracking tracked(UUID shipmentId, String awb, Instant registeredAt) {
        ShipwayTracking t = new ShipwayTracking();
        t.setCompanyId(COMPANY);
        t.setShipmentId(shipmentId);
        t.setAwb(awb);
        t.setCarrierId(3);
        t.setOrderId("OC" + awb);
        t.setRegisteredAt(registeredAt);
        t.setNextCheckAt(NOW);
        rows.add(t);
        return t;
    }

    @Test
    void registersNewRowWithOfficeContactNotReceiver() {
        UUID s = UUID.randomUUID();
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD998877")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        PushOrder o = pushed.getValue().get(0);
        assertThat(o.orderId()).isEqualTo("OC1001");
        assertThat(o.carrierId()).isEqualTo(3);
        assertThat(o.awb()).isEqualTo("BD998877");
        assertThat(o.firstName()).isEqualTo("Asha");
        assertThat(o.lastName()).isEqualTo("Patil");
        assertThat(o.phone()).isEqualTo("02012345678").isNotEqualTo("9876543210");
        assertThat(o.email()).isEqualTo("pune@occpl.test");
        assertThat(o.company()).hasSizeLessThanOrEqualTo(35);
        assertThat(rows).singleElement().satisfies(t -> {
            assertThat(t.getRegisteredAt()).isEqualTo(NOW);
            assertThat(t.getNextCheckAt()).isEqualTo(NOW);
            assertThat(t.getCourier()).isEqualTo("Bluedart");
        });
    }

    @Test
    void branchWithoutContactUsesCompanyContact() {
        when(branches.findByIdWithinCompany(BRANCH, COMPANY)).thenReturn(Optional.of(new Branch()));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(UUID.randomUUID(), "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        assertThat(pushed.getValue().get(0).phone()).isEqualTo("09999999999");
        assertThat(pushed.getValue().get(0).email()).isEqualTo("office@occpl.test");
    }

    @Test
    void changedForwardingNumberRepushes() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "OLD123", NOW.minus(Duration.ofDays(2)));
        t.setStatusText("In Transit");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "NEW456")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        assertThat(pushed.getValue().get(0).awb()).isEqualTo("NEW456");
        assertThat(pushed.getValue().get(0).orderId()).isEqualTo("OC1001-2");
        assertThat(t.getOrderId()).isEqualTo("OC1001-2");
        assertThat(t.getAwb()).isEqualTo("NEW456");
        assertThat(t.getStatusText()).isNull();
        assertThat(t.getRegisteredAt()).isEqualTo(NOW);
    }

    @Test
    void asksOnlyDueRowsOldestFirstCappedAt300() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(1)));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));
        when(trackings.findDue(eq(COMPANY), eq(NOW), any())).thenReturn(List.of(t));
        Track track = new Track("INT", "In Transit", "Bluedart", null, "BD1");
        when(client.track(ACCOUNT, "OCBD1")).thenReturn(track);

        int asked = service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(trackings).findDue(eq(COMPANY), eq(NOW), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(300);
        verify(applier).apply(t, track, "Bluedart", CO_LOADER, null, NOW);
        verify(client, never()).push(any(), anyList());
        assertThat(asked).isEqualTo(1);
    }

    @Test
    void stopsWhenCourierRemoved() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(1)));
        bluedart.setShipwayCarrierId(null);
        bluedart.setName("Air Point");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("NO_COURIER");
        verify(client, never()).push(any(), anyList());
    }

    @Test
    void stopsWhenNoLongerOnAnOpenDrsRow() {
        ShipwayTracking t = tracked(UUID.randomUUID(), "BD1", NOW.minus(Duration.ofDays(1)));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of());

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("STAFF_UPDATED");
    }

    @Test
    void stopsAfter30Days() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(31)));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("EXPIRED");
    }

    @Test
    void credentialFailureStopsCompanyAndMarksIntegration() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        ShipwayTracking t1 = tracked(s1, "BD1", NOW.minus(Duration.ofDays(1)));
        ShipwayTracking t2 = tracked(s2, "BD2", NOW.minus(Duration.ofDays(1)));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s1, "OC1", "BD1"), row(s2, "OC2", "BD2")));
        when(trackings.findDue(eq(COMPANY), eq(NOW), any())).thenReturn(List.of(t1, t2));
        when(client.track(eq(ACCOUNT), anyString())).thenThrow(new ShipwayException("Shipway: Invalid Email address or Password", true));
        CourierIntegration integration = new CourierIntegration();
        when(integrations.findByProvider(COMPANY, "SHIPWAY")).thenReturn(Optional.of(integration));

        service.syncCompany(COMPANY, NOW);

        verify(client, times(1)).track(eq(ACCOUNT), anyString());
        assertThat(integration.getLastTestOk()).isFalse();
        assertThat(integration.getLastTestMessage()).contains("Invalid Email address or Password");
        verify(integrations).save(integration);
    }

    @Test
    void otherFailureKeepsRowAndRetriesNextHour() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(1)));
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1", "BD1")));
        when(trackings.findDue(eq(COMPANY), eq(NOW), any())).thenReturn(List.of(t));
        when(client.track(eq(ACCOUNT), anyString())).thenThrow(new ShipwayException("Shipway could not be reached (X).", false));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getPushError()).isEqualTo("Shipway could not be reached (X).");
        assertThat(t.getNextCheckAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(t.getStoppedReason()).isNull();
    }

    @Test
    void disabledAccountDoesNothing() {
        when(credentials.shipway(COMPANY)).thenReturn(ShipwayAccount.NONE);

        assertThat(service.syncCompany(COMPANY, NOW)).isZero();

        verify(assignments, never()).findOpenCoLoaderForwarded(any());
    }

    @Test
    void checkDrsAsksEveryRowNow() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        ShipwayTracking t1 = tracked(s1, "BD1", NOW.minus(Duration.ofDays(1)));
        t1.setNextCheckAt(NOW.plus(Duration.ofMinutes(50)));
        tracked(s2, "BD2", NOW.minus(Duration.ofDays(1)));
        ForwardedRow other = new ForwardedRow(s2, "OC2", "BD2", CO_LOADER, BRANCH, "DRS000999", "B", "1");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s1, "OC1", "BD1"), other));
        when(client.track(eq(ACCOUNT), anyString())).thenReturn(new Track("INT", "In Transit", "Bluedart", null, "BD1"));

        int asked = service.checkDrs(COMPANY, "DRS000123", NOW);

        assertThat(asked).isEqualTo(1);
        verify(applier).apply(eq(t1), any(), eq("Bluedart"), eq(CO_LOADER), any(), eq(NOW));
    }

    @Test
    void secondAwbChangeCountsOn() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "OLD123", NOW.minus(Duration.ofDays(2)));
        t.setOrderId("OC1001-2");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "NEW456")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getOrderId()).isEqualTo("OC1001-3");
    }

    @Test
    void redispatchedOnNewDrsIsTrackedAgain() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(3)));
        t.setDrsNumber("DRS000100");
        t.setStoppedReason("STAFF_UPDATED");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isNull();
        assertThat(t.getDrsNumber()).isEqualTo("DRS000123");
        assertThat(t.getRegisteredAt()).isEqualTo(NOW);
        assertThat(t.getOrderId()).isEqualTo("OC1001-2");
    }

    @Test
    void stoppedOnSameDrsStaysStopped() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(3)));
        t.setDrsNumber("DRS000123");
        t.setStoppedReason("STAFF_UPDATED");
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("STAFF_UPDATED");
        verify(client, never()).push(any(), anyList());
    }

    @Test
    void asksAboutTheRowSaveReturned() {
        UUID s = UUID.randomUUID();
        List<ShipwayTracking> saved = new ArrayList<>();
        when(trackings.save(any(ShipwayTracking.class))).thenAnswer(i -> {
            ShipwayTracking in = i.getArgument(0);
            ShipwayTracking copy = new ShipwayTracking();
            copy.setShipmentId(in.getShipmentId());
            copy.setAwb(in.getAwb());
            copy.setCarrierId(in.getCarrierId());
            copy.setOrderId(in.getOrderId());
            copy.setDrsNumber(in.getDrsNumber());
            copy.setRegisteredAt(in.getRegisteredAt());
            copy.setNextCheckAt(in.getNextCheckAt());
            rows.removeIf(r -> r.getShipmentId().equals(in.getShipmentId()));
            rows.add(copy);
            saved.add(copy);
            return copy;
        });
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(s, "OC1001", "BD1")));
        when(client.track(eq(ACCOUNT), anyString())).thenReturn(new Track("INT", "In Transit", "Bluedart", null, "BD1"));

        service.checkDrs(COMPANY, "DRS000123", NOW);

        ArgumentCaptor<ShipwayTracking> asked = ArgumentCaptor.forClass(ShipwayTracking.class);
        verify(applier).apply(asked.capture(), any(), any(), any(), any(), any());
        assertThat(asked.getValue()).isSameAs(saved.get(saved.size() - 1));
    }

    @Test
    void shipwayDownStopsCompanyRunAfterThreeFailures() {
        List<ShipwayTracking> due = new ArrayList<>();
        List<ForwardedRow> candidates = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            UUID s = UUID.randomUUID();
            due.add(tracked(s, "BD" + i, NOW.minus(Duration.ofDays(1))));
            candidates.add(row(s, "OC" + i, "BD" + i));
        }
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(candidates);
        when(trackings.findDue(eq(COMPANY), eq(NOW), any())).thenReturn(due);
        when(client.track(eq(ACCOUNT), anyString())).thenThrow(new ShipwayException("Shipway could not be reached (X).", false));

        service.syncCompany(COMPANY, NOW);

        verify(client, times(3)).track(eq(ACCOUNT), anyString());
    }

    private static final UUID DNS_USER = UUID.randomUUID();

    private ForwardedRow userRow(UUID shipmentId, String number, String awb) {
        return new ForwardedRow(shipmentId, number, awb, null, DNS_USER, BRANCH, "DRS000608", "Fuji Electric", "9345197207");
    }

    private void mapDnsUserToBluedart() {
        com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier m = new com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier();
        m.setUserId(DNS_USER);
        m.setCarrierId(3);
        m.setCarrierName("Bluedart");
        when(userCouriers.findAllWithinCompany(COMPANY)).thenReturn(List.of(m));
    }

    @Test
    void deliveryUserRunIsRegisteredWithTheUsersCourier() {
        mapDnsUserToBluedart();
        UUID s = UUID.randomUUID();
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(s, "279584", "21177224084")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        assertThat(pushed.getValue().get(0).carrierId()).isEqualTo(3);
        assertThat(pushed.getValue().get(0).awb()).isEqualTo("21177224084");
        assertThat(pushed.getValue().get(0).phone()).isEqualTo("02012345678");
        assertThat(rows).singleElement().extracting(ShipwayTracking::getCourier).isEqualTo("Bluedart");
    }

    @Test
    void deliveryUserWithoutCourierIsNotTracked() {
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(UUID.randomUUID(), "279584", "21177224084")));

        service.syncCompany(COMPANY, NOW);

        verify(client, never()).push(any(), anyList());
        assertThat(rows).isEmpty();
    }

    @Test
    void deliveryUserCourierRemovedStopsTracking() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "21177224084", NOW.minus(Duration.ofDays(1)));
        t.setAssigneeId(DNS_USER);
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(s, "279584", "21177224084")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("NO_COURIER");
    }

    @Test
    void deliveryUserRunIsAskedWithTheUserAsAssignee() {
        mapDnsUserToBluedart();
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "21177224084", NOW.minus(Duration.ofDays(1)));
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(s, "279584", "21177224084")));
        when(trackings.findDue(eq(COMPANY), eq(NOW), any())).thenReturn(List.of(t));
        Track track = new Track("INT", "In Transit", "Bluedart", null, "21177224084");
        when(client.track(eq(ACCOUNT), anyString())).thenReturn(track);

        service.syncCompany(COMPANY, NOW);

        verify(applier).apply(t, track, "Bluedart", null, DNS_USER, NOW);
    }

    @Test
    void movedToAnotherUserOfTheSameCourierGetsAFreshRegistration() {
        UUID other = UUID.randomUUID();
        com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier a = new com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier();
        a.setUserId(DNS_USER); a.setCarrierId(3); a.setCarrierName("Bluedart");
        com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier b = new com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier();
        b.setUserId(other); b.setCarrierId(3); b.setCarrierName("Bluedart");
        when(userCouriers.findAllWithinCompany(COMPANY)).thenReturn(List.of(a, b));
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "21177224084", NOW.minus(Duration.ofDays(1)));
        t.setOrderId("279584");
        t.setAssigneeId(DNS_USER);
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(
                new ForwardedRow(s, "279584", "21177224084", null, other, BRANCH, "DRS000608", "F", "1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getAssigneeId()).isEqualTo(other);
        assertThat(t.getOrderId()).isEqualTo("279584-2");
        assertThat(t.getRegisteredAt()).isEqualTo(NOW);
    }

    @Test
    void coLoaderRowMovedToAnUnmappedUserStopsAsStaffUpdated() {
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "BD1", NOW.minus(Duration.ofDays(1)));
        t.setAssigneeId(CO_LOADER);
        mapDnsUserToBluedart();
        UUID ravi = UUID.randomUUID();
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(
                new ForwardedRow(s, "OC1001", "BD1", null, ravi, BRANCH, "DRS000123", "A", "1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isEqualTo("STAFF_UPDATED");
    }

    private void nameDnsUser(String first, String last) {
        com.courier.modules.auth.domain.User u = new com.courier.modules.auth.domain.User();
        u.setId(DNS_USER);
        u.setCompanyId(COMPANY);
        u.setFirstName(first);
        u.setLastName(last);
        when(users.findAllById(any())).thenReturn(List.of(u));
    }

    @Test
    void unlinkedUserNamedAfterACourierIsSentWithThatCourier() {
        nameDnsUser("Trackon Couriers", "Pvt Ltd");
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(UUID.randomUUID(), "726663", "53709948062")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        assertThat(pushed.getValue().get(0).carrierId()).isEqualTo(23);
        assertThat(rows).singleElement().extracting(ShipwayTracking::getCourier).isEqualTo("Trackon");
    }

    @Test
    void unlinkedCoLoaderNamedAfterACourierIsSentWithThatCourier() {
        bluedart.setShipwayCarrierId(null);
        when(assignments.findOpenCoLoaderForwarded(COMPANY)).thenReturn(List.of(row(UUID.randomUUID(), "OC1001", "BD1")));

        service.syncCompany(COMPANY, NOW);

        ArgumentCaptor<List<PushOrder>> pushed = ArgumentCaptor.forClass(List.class);
        verify(client).push(eq(ACCOUNT), pushed.capture());
        assertThat(pushed.getValue().get(0).carrierId()).isEqualTo(3);
    }

    @Test
    void theLinkedCourierWinsOverTheName() {
        mapDnsUserToBluedart();
        nameDnsUser("Trackon", "Courier");
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(UUID.randomUUID(), "1", "A1")));

        service.syncCompany(COMPANY, NOW);

        assertThat(rows).singleElement().extracting(ShipwayTracking::getCarrierId).isEqualTo(3);
        verify(client, never()).carriers(any());
    }

    @Test
    void courierListFailureKeepsRowsMatchedEarlier() {
        when(client.carriers(ACCOUNT)).thenReturn(List.of());
        UUID s = UUID.randomUUID();
        ShipwayTracking t = tracked(s, "21177224084", NOW.minus(Duration.ofDays(1)));
        t.setAssigneeId(DNS_USER);
        when(assignments.findOpenUserForwarded(COMPANY)).thenReturn(List.of(userRow(s, "279584", "21177224084")));

        service.syncCompany(COMPANY, NOW);

        assertThat(t.getStoppedReason()).isNull();
        assertThat(t.getCarrierId()).isEqualTo(3);
    }
}
