package com.courier.modules.manifest.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.manifest.domain.Vehicle;
import com.courier.modules.manifest.domain.VehicleStatus;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Manifest create/dispatch orchestration, with Shipment/Vehicle/User all mocked — mirrors
 * {@code shipment.application.ShipmentServiceImplTest}'s shape. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManifestServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();

    @Mock private ManifestRepository manifestRepository;
    @Mock private ShipmentService shipmentService;
    @Mock private VehicleService vehicleService;
    @Mock private CoLoaderService coLoaderService;
    @Mock private UserService userService;
    @Mock private AuditService auditService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private com.courier.modules.company.application.CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.communication.application.CommunicationSettingService communicationSettingService;
    @Mock private com.courier.modules.communication.application.provider.SmsProvider smsProvider;
    @Mock private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Mock private com.courier.modules.manifest.domain.BranchDirectoryPort branchDirectory;
    @Mock private com.courier.modules.manifest.domain.HubOutScanCheckPort hubOutScanCheck;

    @Mock
    private com.courier.modules.manifest.domain.VendorContactPort vendorContacts;
    @Mock
    private com.courier.modules.manifest.domain.ManifestCloseCheckPort closeCheck;
    @Mock
    private com.courier.modules.shipment.domain.UserLookupPort userLookup;
    private ManifestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ManifestServiceImpl(manifestRepository, shipmentService, vehicleService, coLoaderService,
                userService, auditService, ewayBillService, companySettingsService,
                communicationSettingService, smsProvider, passwordEncoder, objectMapper,
                branchDirectory, hubOutScanCheck, vendorContacts, closeCheck, userLookup);
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        when(manifestRepository.save(any(Manifest.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        com.courier.shared.activity.application.ActivityContext.clear();
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("findDispatchedForCurrentDriver asks only for (company, caller, DISPATCHED) and returns just that result")
    void findDispatchedForCurrentDriverBindsCaller() {
        Manifest mine = new Manifest();
        when(manifestRepository.findByCompanyIdAndDriverUserIdAndStatusOrderByCreatedAtDesc(
                COMPANY, CALLER, com.courier.modules.manifest.domain.ManifestStatus.DISPATCHED)).thenReturn(List.of(mine));

        assertThat(service.findDispatchedForCurrentDriver()).containsExactly(mine);
        verify(manifestRepository).findByCompanyIdAndDriverUserIdAndStatusOrderByCreatedAtDesc(
                COMPANY, CALLER, com.courier.modules.manifest.domain.ManifestStatus.DISPATCHED);
        verify(manifestRepository, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class));
    }

    @Test
    @DisplayName("deliveryPersonCannotListOrSummariseManifests: branch-wide reads are office work")
    void deliveryPersonCannotListOrSummariseManifests() {
        AuthenticatedUser dp = new AuthenticatedUser(CALLER, COMPANY, "dp@test.com", Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(dp, null, dp.authorities()));

        assertThatThrownBy(() -> service.summaryStats(com.courier.modules.manifest.domain.ManifestCriteria.none()))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        assertThatThrownBy(() -> service.search(com.courier.modules.manifest.domain.ManifestCriteria.none(),
                org.springframework.data.domain.Pageable.unpaged()))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        verify(manifestRepository, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class));
    }

    @Test
    @DisplayName("deliveryPersonReadsOnlyManifestsTheyDrive: 404 for any other manifest")
    void deliveryPersonReadsOnlyManifestsTheyDrive() {
        AuthenticatedUser dp = new AuthenticatedUser(CALLER, COMPANY, "dp@test.com", Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(dp, null, dp.authorities()));
        Manifest mine = Manifest.builder().driverUserId(CALLER).build();
        mine.setId(UUID.randomUUID());
        Manifest other = Manifest.builder().driverUserId(UUID.randomUUID()).build();
        other.setId(UUID.randomUUID());
        Manifest noDriver = Manifest.builder().build();
        noDriver.setId(UUID.randomUUID());
        for (Manifest m : List.of(mine, other, noDriver)) {
            when(manifestRepository.findByIdWithinCompany(m.getId(), COMPANY)).thenReturn(Optional.of(m));
        }

        assertThat(service.getById(mine.getId())).isSameAs(mine);
        assertThatThrownBy(() -> service.getById(other.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getById(noDriver.getId())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("officeReadsAnyManifestUnchanged")
    void officeReadsAnyManifestUnchanged() {
        Manifest other = Manifest.builder().driverUserId(UUID.randomUUID()).build();
        other.setId(UUID.randomUUID());
        when(manifestRepository.findByIdWithinCompany(other.getId(), COMPANY)).thenReturn(Optional.of(other));
        assertThat(service.getById(other.getId())).isSameAs(other);
    }

    @Test
    @DisplayName("create attaches every shipment id, one call per id, through the shipment module's own seam")
    void createAttachesEveryShipment() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(s1, s2), "remarks"));

        assertThat(created.getStatus()).isEqualTo(ManifestStatus.CREATED);
        assertThat(created.getBookingBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(created.getDestinationCity()).isEqualTo("Pune");
        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");
        verify(shipmentService).attachToManifest(s2, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");
    }

    @Test
    @DisplayName("create saves the CD number, trimmed; blank is none")
    void createSavesCdNumber() {
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);
        java.util.function.Function<String, Manifest> create = cd -> service.create(new CreateManifestCommand(BOOKING_BRANCH, DELIVERY_BRANCH,
                DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null, false,
                com.courier.modules.shipment.domain.FlowType.STANDARD, cd));

        assertThat(create.apply(" CD-5512 ").getForwardingNumber()).isEqualTo("CD-5512");
        assertThat(create.apply("  ").getForwardingNumber()).isNull();
        assertThat(create.apply(null).getForwardingNumber()).isNull();
    }

    @Test
    @DisplayName("create with hubTransfer attaches through the hub path when the delivery branch is a hub")
    void createHubTransferAttachesViaHub() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);
        when(branchDirectory.findBranch(DELIVERY_BRANCH, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(DELIVERY_BRANCH, COMPANY, "HUB", true)));

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(s1), null, true));

        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune", true);
    }

    @Test
    @DisplayName("create with hubTransfer refuses a delivery branch that is not a hub")
    void createHubTransferRefusesNonHub() {
        when(branchDirectory.findBranch(DELIVERY_BRANCH, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(DELIVERY_BRANCH, COMPANY, "BRANCH", true)));

        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null, true)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not a hub");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("create refuses an empty shipment list")
    void createRefusesEmptyShipmentList() {
        assertThatThrownBy(() -> service.create(
                new CreateManifestCommand(BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                        List.of(), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at least one shipment");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("create defaults to BRANCH_DELIVERY when deliveryMode is omitted")
    void createDefaultsToBranchDelivery() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, null, "Pune", List.of(s1), null));

        assertThat(created.getDeliveryMode()).isEqualTo(DeliveryMode.BRANCH_DELIVERY);
    }

    @Test
    @DisplayName("create refuses BRANCH_DELIVERY with no delivery branch")
    void createRefusesBranchDeliveryWithoutBranch() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, null, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("delivery branch");
    }

    @Test
    @DisplayName("create refuses DIRECT_COMPANY_DELIVERY with a delivery branch")
    void createRefusesDirectDeliveryWithBranch() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.DIRECT_COMPANY_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Direct Company Delivery");
    }

    @Test
    @DisplayName("create allows DIRECT_COMPANY_DELIVERY with no delivery branch, attaching with a null one")
    void createAllowsDirectDeliveryWithNoBranch() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, null, DeliveryMode.DIRECT_COMPANY_DELIVERY, "Pune", List.of(s1), null));

        assertThat(created.getDeliveryMode()).isEqualTo(DeliveryMode.DIRECT_COMPANY_DELIVERY);
        assertThat(created.getDeliveryBranchId()).isNull();
        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, null, "Pune");
    }

    @Test
    @DisplayName("dispatch refuses a manifest with no shipment")
    void dispatchRefusesWithoutShipments() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of());

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no shipment");
        verify(vehicleService, never()).getById(any());
    }

    @Test
    @DisplayName("dispatch refuses an inactive vehicle")
    void dispatchRefusesInactiveVehicle() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId()))
                .thenReturn(List.of(mock(Shipment.class)));
        Vehicle inactive = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.INACTIVE)
                .active(false).build();
        when(vehicleService.getById(vehicleId)).thenReturn(inactive);

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), vehicleId, UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not active");
    }

    @Test
    @DisplayName("dispatch with a co-loader and no vehicle or driver (Scan → Assign to Branch, as on the earlier portal)")
    void dispatchWithCoLoaderOnly() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID coLoader = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));

        Manifest dispatched = service.dispatch(manifest.getId(), null, null, null, null, null, null, null,
                coLoader, " FWD-8821 ", 3);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(dispatched.getCoLoaderId()).isEqualTo(coLoader);
        assertThat(dispatched.getForwardingNumber()).isEqualTo("FWD-8821");
        assertThat(dispatched.getBagsCount()).isEqualTo(3);
        verify(coLoaderService).requireActive(coLoader);
        verify(vehicleService, never()).getById(any());
        verify(shipmentService).transitionToDispatched(List.of(ready.getId()), manifest.getId(), null, manifest.getBookingBranchId());
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("Draft manifest: trip details, forwarder numbers, add and delete — refused once dispatched")
    void draftEditing() {
        Manifest draft = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(draft.getId(), COMPANY)).thenReturn(Optional.of(draft));
        when(manifestRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        UUID coLoader = UUID.randomUUID();

        service.updateDraft(draft.getId(), coLoader, null, null, 4);
        assertThat(draft.getCoLoaderId()).isEqualTo(coLoader);
        assertThat(draft.getBagsCount()).isEqualTo(4);

        service.updateDraft(draft.getId(), coLoader, null, null, null, 4, " CD-5512 ");
        assertThat(draft.getForwardingNumber()).isEqualTo("CD-5512");
        service.updateDraft(draft.getId(), coLoader, null, null, 4);
        assertThat(draft.getForwardingNumber()).as("a client that does not send it keeps it").isEqualTo("CD-5512");
        assertThatThrownBy(() -> service.updateDraft(draft.getId(), coLoader, null, null, null, 4, "9".repeat(61)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("60");
        service.updateDraft(draft.getId(), coLoader, null, null, null, 4, " ");
        assertThat(draft.getForwardingNumber()).isNull();

        Shipment onIt = Shipment.builder().shipmentNumber("TEST_BR-000011").build();
        onIt.setId(UUID.randomUUID());
        when(shipmentService.findManifestCreatedShipments(draft.getId())).thenReturn(List.of(onIt));
        service.setForwarderNumbers(draft.getId(), Map.of(onIt.getId(), " DT-1 "));
        assertThat(onIt.getForwarderNumber()).isEqualTo("DT-1");
        service.setForwarderNumbers(draft.getId(), Map.of(onIt.getId(), ""));
        assertThat(onIt.getForwarderNumber()).isNull();

        UUID more = UUID.randomUUID();
        service.addShipments(draft.getId(), List.of(more));
        verify(shipmentService).attachToManifest(more, draft.getId(), draft.getBookingBranchId(), draft.getDeliveryBranchId(),
                draft.getDestinationCity(), false);

        service.deleteDraft(draft.getId());
        verify(shipmentService).releaseFromDeletedManifest(draft.getId());
        assertThat(draft.isDeleted()).isTrue();

        Manifest sent = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdWithinCompany(sent.getId(), COMPANY)).thenReturn(Optional.of(sent));
        assertThatThrownBy(() -> service.updateDraft(sent.getId(), null, null, null, 1))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already been dispatched");
        assertThatThrownBy(() -> service.deleteDraft(sent.getId())).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("completeIfAllReceived: a dispatched manifest closes once none of its shipments is still DISPATCHED")
    void completeOnceAllReceived() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        Shipment inScan = Shipment.builder().status(ShipmentStatus.IN_SCAN).build();
        Shipment onRoad = Shipment.builder().status(ShipmentStatus.DISPATCHED).build();

        when(shipmentService.findByManifestIds(List.of(manifest.getId()))).thenReturn(List.of(inScan, onRoad));
        assertThat(service.completeIfAllReceived(manifest.getId())).isFalse();
        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);

        when(shipmentService.findByManifestIds(List.of(manifest.getId()))).thenReturn(List.of(inScan));
        assertThat(service.completeIfAllReceived(manifest.getId())).isTrue();
        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.COMPLETED);
        verify(manifestRepository).save(manifest);
    }

    @Test
    @DisplayName("completeIfAllReceived leaves a not-yet-dispatched manifest alone")
    void completeIgnoresCreated() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        assertThat(service.completeIfAllReceived(manifest.getId())).isFalse();
        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.CREATED);
        verify(shipmentService, never()).findByManifestIds(any());
    }

    @Test
    @DisplayName("With Forwarder No.: each AWB's number is saved on its shipment; a blank one or a shipment not on the manifest is refused")
    void dispatchWithForwarderNumbers() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        Shipment ready = Shipment.builder().shipmentNumber("PUN-000001").build();
        ready.setId(UUID.randomUUID());
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null,
                Map.of(ready.getId(), "  ")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("PUN-000001");
        assertThatThrownBy(() -> service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null,
                Map.of(UUID.randomUUID(), "X1")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not on this manifest");

        service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null,
                Map.of(ready.getId(), " DTDC-77812 "));
        assertThat(ready.getForwarderNumber()).isEqualTo("DTDC-77812");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("dispatch assigns vehicle+driver, moves the manifest to DISPATCHED, and transitions its MANIFEST_CREATED shipments")
    void dispatchHappyPath() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);

        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(dispatched.getVehicleId()).isEqualTo(vehicleId);
        assertThat(dispatched.getDriverUserId()).isEqualTo(driverId);
        verify(shipmentService).transitionToDispatched(
                List.of(ready.getId()), manifest.getId(), vehicleId, manifest.getBookingBranchId());
        verify(shipmentService, never()).markPickedUpForDirectDelivery(any());

        var activity = com.courier.shared.activity.application.ActivityContext.get();
        assertThat(activity).isNotNull();
        assertThat(activity.oldValue()).containsEntry("status", "CREATED");
        assertThat(activity.newValue()).containsEntry("status", "DISPATCHED");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("dispatch on a DIRECT_COMPANY_DELIVERY manifest also marks its shipments picked up directly")
    void dispatchOnDirectDeliveryMarksPickedUp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED, DeliveryMode.DIRECT_COMPANY_DELIVERY, null);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);

        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        verify(shipmentService).markPickedUpForDirectDelivery(List.of(ready.getId()));
    }

    @Test
    @DisplayName("dispatch succeeds with no OTP ever requested — OTP is optional for now")
    void dispatchSucceedsWithoutAnyOtp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId()))
                .thenReturn(List.of(mock(Shipment.class)));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    @DisplayName("verifyDispatchOtp registers a wrong code as a failed attempt")
    void verifyDispatchOtpRejectsWrongCode() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID driverId = UUID.randomUUID();
        manifest.issueDispatchOtp(driverId, "hashed", java.time.Instant.now().plusSeconds(300));
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(passwordEncoder.matches("000000", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> service.verifyDispatchOtp(manifest.getId(), driverId, "000000"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Incorrect OTP");
        assertThat(manifest.getDispatchOtpAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("dispatch refuses a manifest that has already been dispatched")
    void dispatchRefusedTwice() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been dispatched");
        verify(shipmentService, never()).findManifestCreatedShipments(any());
    }

    @Test
    @DisplayName("dispatch refuses a hub-originated manifest when a shipment has not been out-scanned")
    void dispatchRefusesHubManifestWithoutOutScan() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(branchDirectory.findBranch(BOOKING_BRANCH, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(
                        BOOKING_BRANCH, COMPANY, "HUB", true)));
        when(hubOutScanCheck.allScanned(COMPANY, manifest.getId(), List.of(ready.getId()))).thenReturn(false);

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("out-scanned");
        verify(vehicleService, never()).getById(any());
    }

    @Test
    @DisplayName("dispatch succeeds on a hub-originated manifest once every shipment has been out-scanned")
    void dispatchSucceedsHubManifestWhenFullyOutScanned() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(branchDirectory.findBranch(BOOKING_BRANCH, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(
                        BOOKING_BRANCH, COMPANY, "HUB", true)));
        when(hubOutScanCheck.allScanned(COMPANY, manifest.getId(), List.of(ready.getId()))).thenReturn(true);
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a draft manifest names a vendor (Pickup-Delivery Partner), separate from the co-loader")
    void draftNamesAVendor() {
        Manifest draft = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(draft.getId(), COMPANY)).thenReturn(Optional.of(draft));
        UUID vendor = UUID.randomUUID(), notVendor = UUID.randomUUID();
        when(branchDirectory.findBranch(vendor, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(vendor, COMPANY, "PICKUP_DELIVERY_PARTNER", true)));
        when(branchDirectory.findBranch(notVendor, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(notVendor, COMPANY, "BRANCH", true)));

        Manifest saved = service.updateDraft(draft.getId(), null, vendor, null, null, 2);
        assertThat(saved.getVendorBranchId()).isEqualTo(vendor);
        assertThat(saved.getCoLoaderId()).isNull();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.updateDraft(draft.getId(), null, notVendor, null, null, 2))
                .hasMessageContaining("active vendor");
        // The older call (no vendor argument) keeps the vendor already named.
        assertThat(service.updateDraft(draft.getId(), null, null, null, 3).getVendorBranchId()).isEqualTo(vendor);
    }

    @Test
    @DisplayName("unpriced parcels no longer stop dispatch (owner, 2026-12-19); the refusal text still names five at most")
    void dispatchRefusedByCloseCheck() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID coLoader = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        List<com.courier.modules.manifest.domain.ManifestCloseCheckPort.Problem> problems = new java.util.ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            problems.add(new com.courier.modules.manifest.domain.ManifestCloseCheckPort.Problem("AWB" + i, "No rate for last mile to 41100" + i + "."));
        }
        when(closeCheck.problems(COMPANY, manifest.getId(), coLoader)).thenReturn(problems);

        assertThat(com.courier.modules.manifest.domain.ManifestCloseCheckPort.BLOCKS_UNPRICED).isFalse();
        assertThat(ManifestServiceImpl.closeRefusal("MFT-250101-1234", problems))
                .isEqualTo("Manifest MFT-250101-1234 cannot leave: AWB1: No rate for last mile to 411001.; AWB2: No rate for last "
                        + "mile to 411002.; AWB3: No rate for last mile to 411003.; AWB4: No rate for last mile to 411004.; AWB5: No "
                        + "rate for last mile to 411005.; and 2 more.");

        service.dispatch(manifest.getId(), null, null, null, null, null, null, null, coLoader, "LR1", 1);

        verify(shipmentService).transitionToDispatched(any(), any(), any(), any());
    }

    @Test
    @DisplayName("phase 8: a vendor collecting from our office needs its verified OTP; seal and mode are kept")
    void vendorPickupNeedsVerifiedOtp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vendorBranch = UUID.randomUUID();
        UUID vendorUser = UUID.randomUUID();
        manifest.setVendorBranchId(vendorBranch);
        Shipment ready = mock(Shipment.class);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        ManifestService.Handover pickup = new ManifestService.Handover(" SEAL-9 ", com.courier.modules.manifest.domain.TransportMode.ROAD, true);

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null, null, pickup))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Send the pickup OTP");
        assertThatThrownBy(() -> service.dispatch(manifest.getId(), null, null, null, null, null, null, null, UUID.randomUUID(), null,
                null, null, pickup)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("not a co-loader handover");

        manifest.issueDispatchOtp(vendorUser, "hashed", java.time.Instant.now().plusSeconds(300));
        when(vendorContacts.worksAt(COMPANY, vendorUser, vendorBranch)).thenReturn(true);
        assertThatThrownBy(() -> service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null, null, pickup))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Send the pickup OTP"); // issued, not verified
        manifest.registerOtpVerificationAttempt(vendorUser, true);

        Manifest out = service.dispatch(manifest.getId(), null, null, null, null, null, null, null, null, null, null, null, pickup);
        assertThat(out.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(out.getVendorPickupUserId()).isEqualTo(vendorUser);
        assertThat(out.getVendorPickupAt()).isNotNull();
        assertThat(out.getSealNumber()).isEqualTo("SEAL-9");
        assertThat(out.getTransportMode()).isEqualTo(com.courier.modules.manifest.domain.TransportMode.ROAD);
        assertThat(out.stage()).isEqualTo("IN_TRANSIT");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("phase 8: the pickup OTP goes to the vendor's contact; refused with no vendor or no mobile")
    void vendorPickupOtp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        assertThatThrownBy(() -> service.requestVendorPickupOtp(manifest.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Pick the vendor");

        UUID vendorBranch = UUID.randomUUID();
        manifest.setVendorBranchId(vendorBranch);
        assertThatThrownBy(() -> service.requestVendorPickupOtp(manifest.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("mobile number");

        UUID vendorUser = UUID.randomUUID();
        when(vendorContacts.contactFor(COMPANY, vendorBranch))
                .thenReturn(Optional.of(new com.courier.modules.manifest.domain.VendorContactPort.Contact(vendorUser, "Ravi", "9876543210")));
        com.courier.modules.company.domain.CompanySettings settings = mock(com.courier.modules.company.domain.CompanySettings.class);
        when(companySettingsService.get()).thenReturn(settings);
        when(passwordEncoder.encode(any())).thenReturn("hashed");
        when(communicationSettingService.findEnabled(any(), any())).thenReturn(Optional.empty());

        ManifestService.VendorPickupOtpIssued issued = service.requestVendorPickupOtp(manifest.getId());
        assertThat(issued.vendorUserId()).isEqualTo(vendorUser);
        assertThat(issued.vendorName()).isEqualTo("Ravi");
        assertThat(issued.maskedMobile()).doesNotContain("98765432");
        assertThat(manifest.getDispatchOtpDriverId()).isEqualTo(vendorUser);
    }

    @Test
    @DisplayName("phase 8: stages DRAFT, IN_TRANSIT, RECEIVED_AT_HUB, COMPLETED; hub check-in once, only after leaving")
    void stages() {
        Manifest m = existingManifest(ManifestStatus.CREATED);
        assertThat(m.stage()).isEqualTo("DRAFT");
        assertThatThrownBy(() -> m.markHubReceived(CALLER)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("not left");
        m.setStatus(ManifestStatus.DISPATCHED);
        assertThat(m.stage()).isEqualTo("IN_TRANSIT");
        m.markHubReceived(CALLER);
        assertThat(m.stage()).isEqualTo("RECEIVED_AT_HUB");
        assertThatThrownBy(() -> m.markHubReceived(CALLER)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("already");
        m.complete();
        assertThat(m.stage()).isEqualTo("COMPLETED");
    }

    // ---------------------------------------------- created roles (Operations menu ticks)

    private void signedInAs(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "ops@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    @Test
    @DisplayName("createdRoleManifestSearchReadsOwnBranchWithoutUserAdminCheck: the caller's branch comes from the lookup port")
    void createdRoleManifestSearchReadsOwnBranchWithoutUserAdminCheck() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        when(manifestRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());

        service.search(com.courier.modules.manifest.domain.ManifestCriteria.none(),
                org.springframework.data.domain.Pageable.unpaged());

        verify(userService, never()).getById(any());
        verify(userLookup).branchOf(CALLER, COMPANY);
    }

    @Test
    @DisplayName("builtInManifestSearchStillUsesUserService: a branch manager is looked up exactly as before")
    void builtInManifestSearchStillUsesUserService() {
        signedInAs(Roles.BRANCH_MANAGER);
        User me = new User();
        me.setBranchId(BOOKING_BRANCH);
        when(userService.getById(CALLER)).thenReturn(me);
        when(manifestRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());

        service.search(com.courier.modules.manifest.domain.ManifestCriteria.none(),
                org.springframework.data.domain.Pageable.unpaged());

        verify(userService).getById(CALLER);
        verify(userLookup, never()).branchOf(any(), any());
    }

    /** A CREATED manifest ready to dispatch with one shipment and an active vehicle. */
    private Manifest readyToDispatch(UUID vehicleId) {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(vehicleService.getById(vehicleId)).thenReturn(
                Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build());
        return manifest;
    }

    @Test
    @DisplayName("createdRoleDispatchWithOwnBranchDriverProceeds: the driver comes from the lookup port, no user admin read")
    void createdRoleDispatchWithOwnBranchDriverProceeds() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Manifest manifest = readyToDispatch(vehicleId);
        when(userLookup.contactVisibleTo(driverId, CALLER, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(driverId, "Ravi", "9876543210")));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(dispatched.getDriverUserId()).isEqualTo(driverId);
        verify(userService, never()).getById(any());
    }

    @Test
    @DisplayName("createdRoleDispatchRefusesADriverOutsideTheirBranch: 404, nothing dispatched")
    void createdRoleDispatchRefusesADriverOutsideTheirBranch() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Manifest manifest = readyToDispatch(vehicleId);
        when(userLookup.contactVisibleTo(driverId, CALLER, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.CREATED);
        verify(shipmentService, never()).transitionToDispatched(any(), any(), any(), any());
        verify(userService, never()).getById(any());
    }

    @Test
    @DisplayName("createdRoleDispatchOtpRefusesADriverOutsideTheirBranch: 404, no SMS")
    void createdRoleDispatchOtpRefusesADriverOutsideTheirBranch() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID driverId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(userLookup.contactVisibleTo(driverId, CALLER, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requestDispatchOtp(manifest.getId(), driverId))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(smsProvider, never()).send(any(), any());
        verify(userService, never()).getById(any());
    }

    @Test
    @DisplayName("builtInDispatchStillChecksTheDriverThroughUserService")
    void builtInDispatchStillChecksTheDriverThroughUserService() {
        signedInAs(Roles.BRANCH_MANAGER);
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(vehicleService.getById(vehicleId)).thenReturn(
                Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build());
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        verify(userService).getById(driverId);
        verify(userLookup, never()).contactVisibleTo(any(), any(), any());
    }

    @Test
    @DisplayName("createdRoleDispatchOtpReadsTheDriverFromTheLookupPort")
    void createdRoleDispatchOtpReadsTheDriverFromTheLookupPort() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID driverId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(userLookup.contactVisibleTo(driverId, CALLER, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(driverId, "Ravi Driver", null)));

        assertThatThrownBy(() -> service.requestDispatchOtp(manifest.getId(), driverId))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Ravi Driver has no mobile number");
        verify(userService, never()).getById(any());
    }

    // ---------------------------------------------- created roles: own branch only (Task 8)

    private static final UUID OTHER_BRANCH = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    private jakarta.persistence.criteria.CriteriaBuilder manifestSearchPredicateBuilder() {
        when(manifestRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        service.search(com.courier.modules.manifest.domain.ManifestCriteria.none(),
                org.springframework.data.domain.Pageable.unpaged());
        org.mockito.ArgumentCaptor<org.springframework.data.jpa.domain.Specification<Manifest>> spec =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.jpa.domain.Specification.class);
        verify(manifestRepository).findAll(spec.capture(), any(org.springframework.data.domain.Pageable.class));
        jakarta.persistence.criteria.Root<Manifest> root = mock(jakarta.persistence.criteria.Root.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        jakarta.persistence.criteria.CriteriaQuery<?> query = mock(jakarta.persistence.criteria.CriteriaQuery.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        spec.getValue().toPredicate(root, query, cb);
        return cb;
    }

    @Test
    @DisplayName("createdRoleWithoutBranchManifestSearchMatchesNothing: never company-wide")
    void createdRoleWithoutBranchManifestSearchMatchesNothing() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());

        jakarta.persistence.criteria.CriteriaBuilder cb = manifestSearchPredicateBuilder();

        verify(cb).disjunction();
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchManifestSearchIsUnchanged: still company-wide")
    void builtInBranchManagerWithoutBranchManifestSearchIsUnchanged() {
        signedInAs(Roles.BRANCH_MANAGER);
        when(userService.getById(CALLER)).thenReturn(new User());

        jakarta.persistence.criteria.CriteriaBuilder cb = manifestSearchPredicateBuilder();

        verify(cb, never()).disjunction();
    }

    @Test
    @DisplayName("createdRoleOpensOnlyTheirOwnManifests: booked here, or dispatched to here")
    void createdRoleOpensOnlyTheirOwnManifests() {
        signedInAs("JYOTI_ROLE");
        Manifest draft = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(draft.getId(), COMPANY)).thenReturn(Optional.of(draft));
        Class<com.courier.shared.exception.ResourceNotFoundException> notFound =
                com.courier.shared.exception.ResourceNotFoundException.class;

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        assertThat(service.getById(draft.getId())).isSameAs(draft);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        assertThatThrownBy(() -> service.getById(draft.getId())).isInstanceOf(notFound);
        draft.setStatus(ManifestStatus.DISPATCHED);
        assertThat(service.getById(draft.getId())).isSameAs(draft);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        assertThatThrownBy(() -> service.getById(draft.getId())).isInstanceOf(notFound);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(draft.getId())).isInstanceOf(notFound);
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchOpensManifestsAsBefore")
    void builtInBranchManagerWithoutBranchOpensManifestsAsBefore() {
        signedInAs(Roles.BRANCH_MANAGER);
        Manifest draft = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(draft.getId(), COMPANY)).thenReturn(Optional.of(draft));

        assertThat(service.getById(draft.getId())).isSameAs(draft);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleCreateForAnotherBookingBranchIsNotFound: nothing saved, nothing attached")
    void createdRoleCreateForAnotherBookingBranchIsNotFound() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));

        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null)))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(manifestRepository, never()).save(any());
        verify(shipmentService, never()).attachToManifest(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("createdRoleCreatesForTheirOwnBookingBranch")
    void createdRoleCreatesForTheirOwnBookingBranch() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null));

        assertThat(created.getBookingBranchId()).isEqualTo(BOOKING_BRANCH);
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchCreatesAsBefore")
    void builtInBranchManagerWithoutBranchCreatesAsBefore() {
        signedInAs(Roles.BRANCH_MANAGER);
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null));

        assertThat(created.getBookingBranchId()).isEqualTo(BOOKING_BRANCH);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleDispatchOfAnotherBranchManifestIsNotFound: nothing dispatched")
    void createdRoleDispatchOfAnotherBranchManifestIsNotFound() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        UUID vehicleId = UUID.randomUUID();
        Manifest manifest = readyToDispatch(vehicleId);

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), vehicleId, null, null, null, null, null, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requestDispatchOtp(manifest.getId(), UUID.randomUUID()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeShipment(manifest.getId(), UUID.randomUUID()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.verifyDispatchOtp(manifest.getId(), UUID.randomUUID(), "1234"))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.CREATED);
        verify(shipmentService, never()).transitionToDispatched(any(), any(), any(), any());
        verify(shipmentService, never()).detachFromManifest(any(), any());
        verify(smsProvider, never()).send(any(), any());
        verify(manifestRepository, never()).save(any());
    }

    private Manifest existingManifest(ManifestStatus status) {
        return existingManifest(status, DeliveryMode.BRANCH_DELIVERY, DELIVERY_BRANCH);
    }

    private Manifest existingManifest(ManifestStatus status, DeliveryMode deliveryMode, UUID deliveryBranchId) {
        Manifest manifest = Manifest.builder()
                .manifestNumber("MFT-250101-1234")
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(deliveryBranchId)
                .deliveryMode(deliveryMode)
                .status(status)
                .build();
        manifest.setCompanyId(COMPANY);
        return manifest;
    }
}
