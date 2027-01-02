package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.MonthlyShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shipment Movement's own four steps (the shipment-side half of Dispatch, In
 * Scan, Out For Delivery, Deliver) — booking/pricing collaborators are unused here and
 * left un-stubbed (lenient), the same style {@code ShipmentServiceImplTest} uses for its
 * own cancel/update-only tests. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentMovementServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();
    private static final UUID CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID SECOND_CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentItemRepository itemRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private ShipmentDocumentRepository documentRepository;
    @Mock private DeliveryAssignmentRepository deliveryAssignmentRepository;
    @Mock private MonthlyShipmentNumberRepository monthlyShipmentNumberRepository;
    @Mock private CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.CompanyDrsSequenceRepository companyDrsSequenceRepository;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private RateService rateService;
    @Mock private RouteService routeService;
    @Mock private PricingEngine pricingEngine;
    @Mock private WalletService walletService;
    @Mock private UserService userService;
    @Mock private BranchService branchService;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.crossing.application.CrossingService crossingService;
    @Mock private com.courier.modules.support.application.TicketService ticketService;
    @Mock private com.courier.modules.support.application.TicketCategoryService ticketCategoryService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private com.courier.modules.districtfreight.application.FreightCalculationService freightCalculationService;
    @Mock private com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;
    @Mock private AuditService auditService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private FileStoragePort fileStoragePort;
    @Mock private ShipmentAssetRepository shipmentAssetRepository;
    @Mock private com.courier.modules.shipment.domain.DeliveryDispatchOtpRepository deliveryDispatchOtpRepository;
    @Mock private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Mock private com.courier.modules.company.application.CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.communication.application.CommunicationSettingService communicationSettingService;
    @Mock private com.courier.modules.communication.application.provider.SmsProvider smsProvider;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private final com.courier.modules.shipment.application.ShipmentPaymentService shipmentPaymentService =
            org.mockito.Mockito.mock(com.courier.modules.shipment.application.ShipmentPaymentService.class);
    private final com.courier.modules.manifest.application.CoLoaderService coLoaderLookup =
            org.mockito.Mockito.mock(com.courier.modules.manifest.application.CoLoaderService.class);
    private final com.courier.modules.shipment.domain.UserLookupPort userLookup =
            org.mockito.Mockito.mock(com.courier.modules.shipment.domain.UserLookupPort.class);
    private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ShipmentServiceImpl(shipmentRepository, itemRepository, chargeRepository,
                historyRepository, documentRepository, deliveryAssignmentRepository,
                monthlyShipmentNumberRepository, companyShipmentSequenceRepository, companyDrsSequenceRepository,
                serviceTypeService, packageTypeService, paymentModeService,
                rateService, routeService, pricingEngine, new PricingProperties(), walletService,
                userService, branchService, org.mockito.Mockito.mock(com.courier.modules.shipment.domain.BranchLookupPort.class), org.mockito.Mockito.mock(com.courier.modules.master.domain.PaymentModeRepository.class), org.mockito.Mockito.mock(com.courier.modules.master.domain.ServiceTypeRepository.class), org.mockito.Mockito.mock(com.courier.modules.master.domain.PackageTypeRepository.class), customerService, crossingService, ticketService, ticketCategoryService,
                ewayBillService, freightCalculationService,
                applicableChargesCalculator,
                new com.courier.modules.charge.application.BookingChargeServiceImpl(
                        org.mockito.Mockito.mock(com.courier.modules.charge.domain.BookingChargeRateRepository.class),
                        org.mockito.Mockito.mock(com.courier.modules.charge.domain.ShipmentBookingChargeRepository.class),
                        bookingSettingsMock(),
                        org.mockito.Mockito.mock(com.courier.modules.customer.application.CustomerPortalLookup.class), auditService,
                        new com.fasterxml.jackson.databind.ObjectMapper()),
                auditService, eventPublisher, fileStoragePort,
                shipmentAssetRepository, deliveryDispatchOtpRepository, passwordEncoder, companySettingsService,
                communicationSettingService, smsProvider, objectMapper, shipmentPaymentService, coLoaderLookup,
                org.mockito.Mockito.mock(com.courier.modules.pod.domain.PodVerificationRepository.class),
                userLookup,
                org.mockito.Mockito.mock(DeliveryCollectionService.class));
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(inv -> inv.getArgument(0));
        // Default: collect-at-booking, so scanOneIn's finalDestination branch (which now
        // unconditionally reads the payment mode) doesn't publish ToPayReceivedAtDeliveryBranch
        // for tests that don't care about payment mode at all. Overridden per test below.
        when(paymentModeService.getById(any())).thenReturn(paymentMode(true));
        // Collect-at-booking now also fetches the charge and checks instantCommission at
        // scanOneIn's finalDestination — harmless defaults (no commission, since
        // instantCommission is off) for tests that don't care about commission at all.
        // Overridden per test below.
        when(chargeRepository.findByShipmentIdWithinCompany(any(), any()))
                .thenReturn(Optional.of(ShipmentCharge.builder().build()));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE").build());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // -------------------------------------------------------------------- attachToManifest

    @Test
    @DisplayName("attachToManifest refuses a shipment that is not BOOKED")
    void attachRefusesNotBooked() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("BOOKED");
    }

    @Test
    @DisplayName("attachToManifest refuses a shipment travelling a different lane")
    void attachRefusesDifferentLane() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, UUID.randomUUID(), DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different lane");
    }

    @Test
    @DisplayName("an in-scanned shipment can be sent on from its branch: re-routed to the manifest's destination")
    void attachInScannedReroutes() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        UUID onward = UUID.randomUUID();

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, DELIVERY_BRANCH, onward, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getManifestId()).isEqualTo(MANIFEST);
        assertThat(result.getDeliveryBranchId()).isEqualTo(onward);
        assertThat(result.getNextLocationId()).isEqualTo(onward);
        assertThat(result.getCurrentLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("an in-scanned shipment at another branch cannot be put on this branch's manifest")
    void attachInScannedElsewhereRefused() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(shipment.getId(), MANIFEST, BOOKING_BRANCH, UUID.randomUUID(), null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not at this branch");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("attachToManifest moves a BOOKED shipment on the right lane to MANIFEST_CREATED")
    void attachHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getManifestId()).isEqualTo(MANIFEST);
    }

    @Test
    @DisplayName("attachToManifest matches a freshly booked shipment by destination city "
            + "when Load Sheet hasn't assigned it a delivery branch yet")
    void attachMatchesByDestinationCityWhenUnassigned() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Pune");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("hub transfer attaches an unassigned shipment with no destination city, "
            + "whatever its own city, and sets only the next stop")
    void attachHubTransferNeedsNoDestinationCity() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null, true);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getDeliveryBranchId()).isNull();
    }

    @Test
    @DisplayName("attachToManifest refuses an unassigned shipment going to a different city")
    void attachRefusesWrongDestinationCity() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, "Pune"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Pune");
    }

    @Test
    @DisplayName("attachToManifest sends an unassigned shipment straight to the chosen branch "
            + "when the manifest names no destination city")
    void attachWithNoDestinationCityAssignsChosenBranch() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("attachToManifest accepts a READY_FOR_MANIFEST shipment for its second leg, "
            + "matched on current/next location rather than its fixed booking/delivery branch")
    void attachAcceptsSecondLegAfterCrossingHop() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
    }

    @Test
    @DisplayName("attachToManifest still refuses a second-leg shipment on the wrong lane")
    void attachRefusesSecondLegWrongLane() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different lane");
    }

    @Test
    @DisplayName("detachFromManifest reverts a shipment past its first crossing hop to "
            + "READY_FOR_MANIFEST, not BOOKED")
    void detachRevertsToReadyForManifestPastFirstHop() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(result.getManifestId()).isNull();
    }

    @Test
    @DisplayName("detachFromManifest still reverts a first-leg shipment to BOOKED")
    void detachRevertsToBookedOnFirstLeg() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("an in-scanned parcel put on a manifest and taken off again is back to IN_SCAN here, ready for a DRS")
    void detachRestoresAnInScannedShipment() {
        Shipment shipment = onwardManifested();
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                line(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, null),
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, DELIVERY_BRANCH),
                line(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, DELIVERY_BRANCH)));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(result.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getNextLocationId()).isNull();
        assertThat(result.getManifestId()).isNull();
    }

    @Test
    @DisplayName("a parcel left READY_FOR_MANIFEST by an earlier removal is restored to IN_SCAN by the next one")
    void detachRestoresAfterRepeatedRemovals() {
        Shipment shipment = onwardManifested();
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, DELIVERY_BRANCH),
                line(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, DELIVERY_BRANCH),
                line(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.READY_FOR_MANIFEST, null),
                line(ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED, BOOKING_BRANCH)));

        assertThat(service.detachFromManifest(shipment.getId(), MANIFEST).getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("an in-scan before the parcel's last dispatch does not count: it is at a hub now, READY_FOR_MANIFEST")
    void detachIgnoresAnInScanBeforeTheLastDispatch() {
        Shipment shipment = onwardManifested();
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, DELIVERY_BRANCH),
                line(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, DELIVERY_BRANCH),
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.READY_FOR_MANIFEST, DELIVERY_BRANCH),
                line(ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED, BOOKING_BRANCH)));

        assertThat(service.detachFromManifest(shipment.getId(), MANIFEST).getStatus())
                .isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    @Test
    @DisplayName("a return taken off its return manifest stays READY_FOR_MANIFEST, still bound for the booking branch")
    void detachLeavesAReturnReadyForManifest() {
        Shipment shipment = onwardManifested();
        shipment.setRto(true);
        shipment.setDeliveryBranchId(BOOKING_BRANCH);
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, DELIVERY_BRANCH),
                line(ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED, DELIVERY_BRANCH)));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(result.getDeliveryBranchId()).isEqualTo(BOOKING_BRANCH);
    }

    /** At DELIVERY_BRANCH, on a manifest from there to another branch. */
    private Shipment onwardManifested() {
        UUID onward = UUID.randomUUID();
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        shipment.setDeliveryBranchId(onward);
        shipment.setNextLocationId(onward);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    private static ShipmentStatusHistory line(ShipmentStatus from, ShipmentStatus to, UUID branch) {
        return ShipmentStatusHistory.builder().previousStatus(from).status(to).branchId(branch)
                .changedAt(java.time.Instant.now()).build();
    }

    // -------------------------------------------------------------------- inScan

    @Test
    @DisplayName("a return in-scanned back at its booking branch waits to be handed back; no delivery-side money moves")
    void inScanOfAReturnAtTheBookingBranch() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setRto(true);
        shipment.setDeliveryBranchId(BOOKING_BRANCH);
        shipment.setNextLocationId(BOOKING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));

        var result = service.inScan(BOOKING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.failureCount()).isZero();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(shipment.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        // No money event: only the status line's own record (for the partner API's status updates) and the return's arrival
        // (vendor billing confirms its RTO line) are published.
        org.mockito.Mockito.verify(eventPublisher, org.mockito.Mockito.never()).publishEvent(org.mockito.ArgumentMatchers.argThat(
                (Object e) -> !(e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.StatusRecorded)
                        && !(e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.RtoReceived)));
        org.mockito.Mockito.verify(eventPublisher).publishEvent(org.mockito.ArgumentMatchers.argThat(
                (Object e) -> e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.RtoReceived r
                        && r.shipmentId().equals(shipment.getId())));
    }

    @Test
    @DisplayName("inScan refuses a shipment that is not DISPATCHED")
    void inScanRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("inScan refuses when the receiving branch does not match the shipment's delivery branch")
    void inScanRefusesWrongBranch() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(UUID.randomUUID(), List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("inScan finds a shipment by its shipment number (what labels and screens show), and a package of it")
    void inScanByShipmentNumber() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setShipmentNumber("115451");
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "115451")).thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(" 115451 "), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        org.mockito.Mockito.verify(shipmentRepository, org.mockito.Mockito.never())
                .findByCompanyIdAndTrackingNumber(any(), org.mockito.ArgumentMatchers.eq("115451"));
    }

    @Test
    @DisplayName("inScan moves a DISPATCHED shipment received at its own delivery branch to IN_SCAN")
    void inScanHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("inScan resolves a label's package id (AWB-002) to its shipment when within numberOfPackages")
    void inScanAcceptsPackageId() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 3);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb + "-002"))
                .thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb + "-002"), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("inScan rejects a package id beyond the shipment's numberOfPackages")
    void inScanRejectsOutOfRangePackageId() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb + "-002"))
                .thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb + "-002"), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("inScan records the caller's remark on the status-history row and the photo as "
            + "an IN_SCAN ShipmentAsset when both are supplied")
    void inScanRecordsRemarkAndPhoto() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null,
                "box damaged, seal broken", "https://x/in-scan.png");

        assertThat(result.successCount()).isEqualTo(1);
        var historyCaptor = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentStatusHistory.class);
        verify(historyRepository).save(historyCaptor.capture());
        assertThat(historyCaptor.getValue().getRemarks()).isEqualTo("box damaged, seal broken");

        var assetCaptor = org.mockito.ArgumentCaptor.forClass(ShipmentAsset.class);
        verify(shipmentAssetRepository).save(assetCaptor.capture());
        assertThat(assetCaptor.getValue().getAssetType()).isEqualTo(ShipmentAssetType.IN_SCAN);
        assertThat(assetCaptor.getValue().getKind()).isEqualTo("PHOTO");
        assertThat(assetCaptor.getValue().getAssetUrl()).isEqualTo("https://x/in-scan.png");
    }

    @Test
    @DisplayName("inScan at a crossing hub (not the final delivery branch) moves the shipment "
            + "to READY_FOR_MANIFEST, not IN_SCAN, and advances nextLocationId")
    void inScanAtCrossingHubAdvancesRoute() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH))
                .thenReturn(Optional.of(SECOND_CROSSING_BRANCH));

        var result = service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getCurrentLocationId()).isEqualTo(CROSSING_BRANCH);
        assertThat(shipment.getNextLocationId()).isEqualTo(SECOND_CROSSING_BRANCH);
    }

    @Test
    @DisplayName("inScan auto-raises a shortage ticket when the operator names shipments that were "
            + "not physically received, and reports the ticket number back")
    void inScanRaisesShortageTicketForMissing() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(ticketCategoryService.listCategories()).thenReturn(List.of(
                com.courier.modules.support.domain.TicketCategory.builder().name("Shipment Issue").active(true).build()));
        com.courier.modules.support.domain.Ticket ticket =
                com.courier.modules.support.domain.Ticket.builder().ticketNumber("TKT-000042").build();
        when(ticketService.create(any())).thenReturn(ticket);

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), "MFT-000001",
                List.of("AWB-MISSING-1", "AWB-MISSING-2"), null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.shortageTicketNumber()).isEqualTo("TKT-000042");
        verify(ticketService).create(any());
    }

    @Test
    @DisplayName("inScan never touches the ticket service when nothing is reported missing")
    void inScanWithoutShortageRaisesNoTicket() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, List.of(), null, null);

        assertThat(result.shortageTicketNumber()).isNull();
        verify(ticketService, never()).create(any());
        assertThat(shipment.getManifestId()).isNull();
    }

    @Test
    @DisplayName("inScan at the last crossing hub routes nextLocationId straight to the "
            + "delivery branch once CrossingService reports no further hop")
    void inScanAtLastCrossingHopRoutesToDeliveryBranch() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH)).thenReturn(Optional.empty());

        service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes a TO_PAY wallet-debit "
            + "event immediately, ahead of actual delivery")
    void inScanAtFinalDestinationPublishesToPayEvent() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("300.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().netAmount()).isEqualByComparingTo("300.0000");
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch never publishes the TO_PAY "
            + "event for COD — the consignee's amount, only real once actually collected at delivery")
    void inScanAtFinalDestinationSkipsToPayEventForCod() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
    }

    @Test
    @DisplayName("inScan at a crossing hub never publishes the TO_PAY event even for a TO_PAY "
            + "shipment — only its own final delivery branch's in-scan does")
    void inScanAtCrossingHubSkipsToPayEvent() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH))
                .thenReturn(Optional.of(SECOND_CROSSING_BRANCH));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));

        service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch credits only the "
            + "booking branch's own commission (not the company's) for a PREPAID shipment "
            + "when its booking branch has instantCommission on")
    void inScanAtFinalDestinationPublishesCommissionWhenInstant() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.getById(shipment.getBookingBranchId())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());
        when(branchService.instantCommissionOf(shipment.getBookingBranchId())).thenReturn(true);

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.InScanCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        // commissionOnBasicFreight (10) + branchCommissionOnOtherAmount (5), never the
        // stored totalCommission, which also folds in the company's own cut.
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
        assertThat(captor.getValue().shipmentId()).isEqualTo(shipment.getId());
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(shipment.getBookingBranchId());
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes no commission "
            + "when the booking branch has instantCommission off")
    void inScanAtFinalDestinationSkipsCommissionWhenNotInstant() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.getById(shipment.getBookingBranchId())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(false).build());

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes no booking-branch "
            + "commission for a TO_PAY/COD shipment — that credits later, on actual delivery")
    void inScanAtFinalDestinationSkipsCommissionWhenNotCollectAtBooking() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().netAmount(BigDecimal.ZERO).build()));

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    // -------------------------------------------------------------------- undoDelivery

    /** A shipment delivered by mistake, with what delivery set: its run, a POD photo, the DELIVERED step and the flags. */
    private Shipment deliveredByMistake(java.time.Instant recordedAt) {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        shipment.setPodApproved(true);
        shipment.setCommissionCredited(true);
        shipment.setCodCollectedAt(recordedAt);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        com.courier.modules.shipment.domain.DeliveryAssignment run = com.courier.modules.shipment.domain.DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(UUID.randomUUID())
                .assignedAt(recordedAt.minusSeconds(3600)).build();
        run.setCompanyId(COMPANY);
        run.markDelivered("Rekha", null, null, null, null, null);
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(run));
        com.courier.modules.shipment.domain.ShipmentAsset photo = com.courier.modules.shipment.domain.ShipmentAsset.builder()
                .shipmentId(shipment.getId()).assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD).kind("PHOTO").build();
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(photo));
        ShipmentStatusHistory booked = ShipmentStatusHistory.builder().shipmentId(shipment.getId()).status(ShipmentStatus.BOOKED)
                .changedAt(recordedAt.minusSeconds(86400)).build();
        ShipmentStatusHistory delivered = ShipmentStatusHistory.builder().shipmentId(shipment.getId()).status(ShipmentStatus.DELIVERED)
                .changedAt(recordedAt).build();
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(booked, delivered));
        return shipment;
    }

    @Test
    @DisplayName("undoDelivery: back at its delivery branch (IN_SCAN) and free for a new DRS, POD removed, flags cleared, reversal event sent")
    void undoDeliveryPutsTheShipmentBack() {
        java.time.Instant recordedAt = java.time.Instant.parse("2026-12-18T10:00:00Z");
        Shipment shipment = deliveredByMistake(recordedAt);

        Shipment result = service.undoDelivery(shipment.getId(), "  Delivered to the wrong address by mistake  ");

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(result.isPodApproved()).isFalse();
        assertThat(result.isCommissionCredited()).isFalse();
        assertThat(result.getCodCollectedAt()).isNull();
        var run = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED);
        assertThat(run.getReceiverName()).isNull();
        assertThat(run.getDeliveredAt()).isNull();
        assertThat(shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY).get(0).getRemovedAt()).isNotNull();
        org.mockito.ArgumentCaptor<ShipmentStatusHistory> step = org.mockito.ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(step.capture());
        assertThat(step.getValue().getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(step.getValue().getPreviousStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(step.getValue().getBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(step.getValue().getRemarks()).isEqualTo("Delivery undone (marked delivered by mistake): Delivered to the wrong address by mistake");
        org.mockito.ArgumentCaptor<Object> events = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).filteredOn(e -> e instanceof ShipmentEvent.DeliveryUndone).singleElement()
                .satisfies(e -> {
                    ShipmentEvent.DeliveryUndone u = (ShipmentEvent.DeliveryUndone) e;
                    assertThat(u.deliveryRecordedAt()).isEqualTo(recordedAt);
                    assertThat(u.shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
                    assertThat(u.reason()).isEqualTo("Delivered to the wrong address by mistake");
                });
    }

    @Test
    @DisplayName("undoDelivery refuses without a reason, and for a shipment that is not delivered")
    void undoDeliveryRefusals() {
        Shipment shipment = deliveredByMistake(java.time.Instant.parse("2026-12-18T10:00:00Z"));
        assertThatThrownBy(() -> service.undoDelivery(shipment.getId(), "   "))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessage("Type why the delivery is being taken back.");
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThatThrownBy(() -> service.undoDelivery(shipment.getId(), "mistake"))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("only a delivered shipment can be marked not delivered");
        verify(historyRepository, never()).save(any());
    }

    @Test
    @DisplayName("undoDelivery: a Branch Manager may take back only a delivery of their own branch")
    void undoDeliveryBranchManagerOwnBranchOnly() {
        AuthenticatedUser manager = new AuthenticatedUser(CALLER, COMPANY, "bm@test.com", Set.of(Roles.BRANCH_MANAGER), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(manager, null, manager.authorities()));
        Shipment shipment = deliveredByMistake(java.time.Instant.parse("2026-12-18T10:00:00Z"));
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(UUID.randomUUID()));
        assertThatThrownBy(() -> service.undoDelivery(shipment.getId(), "mistake"))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("Only the Company Admin, or the manager of its branch");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        assertThat(service.undoDelivery(shipment.getId(), "mistake").getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    // -------------------------------------------------------------------- cancel a delivered shipment

    @Test
    @DisplayName("cancel: a delivered shipment is cancelled; its delivery record, POD and number stay, and the reversal event is sent")
    void cancelDelivered() {
        Shipment shipment = deliveredByMistake(java.time.Instant.parse("2026-12-18T10:00:00Z"));

        Shipment result = service.cancel(shipment.getId(), "  Booked twice  ");

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThat(result.isCommissionCredited()).isFalse();
        assertThat(result.getCodCollectedAt()).isNull();
        var run = deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED);
        assertThat(shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY).get(0).getRemovedAt()).isNull();
        verify(shipmentRepository, never()).renameShipmentNumber(any(), any());
        org.mockito.ArgumentCaptor<ShipmentStatusHistory> step = org.mockito.ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(step.capture());
        assertThat(step.getValue().getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThat(step.getValue().getPreviousStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(step.getValue().getRemarks()).isEqualTo("Booked twice");
        org.mockito.ArgumentCaptor<Object> events = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).filteredOn(e -> e instanceof ShipmentEvent.Cancelled).hasSize(1);
        assertThat(events.getAllValues()).noneMatch(e -> e instanceof ShipmentEvent.DeliveryUndone);
    }

    @Test
    @DisplayName("cancel: a delivered shipment is refused without a reason, on a final invoice or on a cash bill, and from the portal")
    void cancelDeliveredRefusals() {
        Shipment shipment = deliveredByMistake(java.time.Instant.parse("2026-12-18T10:00:00Z"));
        ShipmentEditLookup lookup = org.mockito.Mockito.mock(ShipmentEditLookup.class);
        service.setEditLookup(lookup);
        assertThatThrownBy(() -> service.cancel(shipment.getId(), " ")).hasMessageContaining("reason is required");
        when(lookup.finalInvoiceNumber(COMPANY, shipment.getId())).thenReturn("2026-27/DEC/105");
        assertThatThrownBy(() -> service.cancel(shipment.getId(), "Booked twice"))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("on final invoice 2026-27/DEC/105");
        when(lookup.finalInvoiceNumber(COMPANY, shipment.getId())).thenReturn(null);
        when(lookup.cashBillNumber(COMPANY, shipment.getId())).thenReturn("CB/2026-27/0007");
        assertThatThrownBy(() -> service.cancel(shipment.getId(), "Booked twice")).hasMessageContaining("on cash bill CB/2026-27/0007");
        assertThatThrownBy(() -> service.cancelFromPortal(shipment.getId(), "Booked twice")).hasMessageContaining("can no longer be cancelled");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);

        when(lookup.cashBillNumber(COMPANY, shipment.getId())).thenReturn(null);
        assertThat(service.cancel(shipment.getId(), "Booked twice").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    @DisplayName("cancel: a Branch Manager cancels only a delivery of their own branch, an Operator none")
    void cancelDeliveredRoles() {
        Shipment shipment = deliveredByMistake(java.time.Instant.parse("2026-12-18T10:00:00Z"));
        signIn(Roles.OPERATOR);
        assertThatThrownBy(() -> service.cancel(shipment.getId(), "Booked twice"))
                .hasMessageContaining("Only the Company Admin, or the manager of its branch");
        signIn(Roles.BRANCH_MANAGER);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(UUID.randomUUID()));
        assertThatThrownBy(() -> service.cancel(shipment.getId(), "Booked twice"))
                .hasMessageContaining("Only the Company Admin, or the manager of its branch");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        assertThat(service.cancel(shipment.getId(), "Booked twice").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(CALLER, COMPANY, "u@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    // -------------------------------------------------------------------- takeForDelivery (deliver from any status)

    private Shipment takeable(ShipmentStatus status, UUID callerBranch) {
        Shipment shipment = shipment(status);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        when(shipmentRepository.findByIdWithinCompanyForUpdate(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.ofNullable(callerBranch));
        when(paymentModeService.getById(any())).thenReturn(paymentMode(false)); // To Pay
        return shipment;
    }

    private void verifyToPayBooked(UUID branch, int times) {
        verify(eventPublisher, org.mockito.Mockito.times(times)).publishEvent(org.mockito.ArgumentMatchers.<Object>argThat(
                e -> e instanceof ShipmentEvent.ToPayReceivedAtDeliveryBranch t && t.deliveryBranchId().equals(branch)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ShipmentStatus.class,
            names = {"BOOKED", "READY_FOR_MANIFEST", "MANIFEST_CREATED", "DISPATCHED"})
    @DisplayName("takeForDelivery: a parcel that never arrived goes out from the caller's branch, its To Pay booked there once")
    void takeForDeliveryBeforeArrival(ShipmentStatus from) {
        Shipment shipment = takeable(from, BOOKING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        if (from == ShipmentStatus.MANIFEST_CREATED || from == ShipmentStatus.DISPATCHED) {
            shipment.setManifestId(MANIFEST);
        }

        Shipment result = service.takeForDelivery(shipment.getId());

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(result.getDeliveryBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(result.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        assertThat(result.getNextLocationId()).isNull();
        verifyToPayBooked(BOOKING_BRANCH, 1);
        verify(deliveryAssignmentRepository).save(org.mockito.ArgumentMatchers.argThat(
                a -> CALLER.equals(a.getDeliveryUserId()) && BOOKING_BRANCH.equals(a.getDeliveryBranchId())
                        && a.getDrsNumber() != null));
        // Off an open manifest it must not be dispatched later; off a dispatched one the manifest may now be complete.
        assertThat(result.getManifestId()).isEqualTo(from == ShipmentStatus.DISPATCHED ? MANIFEST : null);
        verify(eventPublisher, org.mockito.Mockito.times(from == ShipmentStatus.DISPATCHED ? 1 : 0))
                .publishEvent(any(ShipmentEvent.ArrivedOffManifest.class));
    }

    @Test
    @DisplayName("takeForDelivery: an in-scanned parcel's To Pay is not booked a second time")
    void takeForDeliveryAfterInScan() {
        Shipment shipment = takeable(ShipmentStatus.IN_SCAN, DELIVERY_BRANCH);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);

        assertThat(service.takeForDelivery(shipment.getId()).getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        verifyToPayBooked(DELIVERY_BRANCH, 0);
    }

    @Test
    @DisplayName("takeForDelivery: in-scanned here, then put on an onward manifest: To Pay is not booked a second time")
    void takeForDeliveryInScannedThenManifested() {
        Shipment shipment = takeable(ShipmentStatus.MANIFEST_CREATED, DELIVERY_BRANCH);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, DELIVERY_BRANCH)));

        assertThat(service.takeForDelivery(shipment.getId()).getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        verifyToPayBooked(DELIVERY_BRANCH, 0);
    }

    @Test
    @DisplayName("takeForDelivery: already in-scanned at another branch, which carries its To Pay: refused")
    void takeForDeliveryInScannedElsewhere() {
        Shipment shipment = takeable(ShipmentStatus.IN_SCAN, BOOKING_BRANCH);
        loginAs(Roles.BRANCH_MANAGER);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);

        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("another branch");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("takeForDelivery: a branch the parcel has nothing to do with cannot take it")
    void takeForDeliveryUnrelatedBranch() {
        Shipment shipment = takeable(ShipmentStatus.DISPATCHED, UUID.randomUUID());
        loginAs(Roles.BRANCH_MANAGER);

        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("your branch");
    }

    private void loginAs(String role) {
        AuthenticatedUser user = new AuthenticatedUser(CALLER, COMPANY, "u@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @Test
    @DisplayName("takeForDelivery: branch staff without a branch are refused")
    void takeForDeliveryNoBranch() {
        Shipment shipment = takeable(ShipmentStatus.BOOKED, null);
        loginAs(Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId())).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("takeForDelivery: an admin without a branch delivers for the parcel's delivery branch")
    void takeForDeliveryAdminNoBranch() {
        Shipment shipment = takeable(ShipmentStatus.DISPATCHED, null);
        assertThat(service.takeForDelivery(shipment.getId()).getCurrentLocationId()).isEqualTo(DELIVERY_BRANCH);
        verifyToPayBooked(DELIVERY_BRANCH, 1);
    }

    @Test
    @DisplayName("takeForDelivery: an admin of another branch delivers an in-scanned parcel for the branch holding it")
    void takeForDeliveryAdminInScannedElsewhere() {
        Shipment shipment = takeable(ShipmentStatus.IN_SCAN, UUID.randomUUID());
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        assertThat(service.takeForDelivery(shipment.getId()).getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        verifyToPayBooked(DELIVERY_BRANCH, 0);
    }

    @Test
    @DisplayName("takeForDelivery: a partner takes only parcels sent to it")
    void takeForDeliveryPartner() {
        Shipment shipment = takeable(ShipmentStatus.BOOKED, BOOKING_BRANCH);
        loginAs(Roles.BRANCH_MANAGER);
        when(branchService.getById(BOOKING_BRANCH)).thenReturn(Branch.builder().branchCode("P1")
                .branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER).build());
        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId())).isInstanceOf(BusinessRuleException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ShipmentStatus.class,
            names = {"DELIVERED", "RETURNED", "CANCELLED", "FORWARDED"})
    @DisplayName("takeForDelivery: closed parcels and those with a courier partner are refused")
    void takeForDeliveryRefused(ShipmentStatus from) {
        Shipment shipment = takeable(from, BOOKING_BRANCH);
        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId())).isInstanceOf(BusinessRuleException.class);
        assertThat(shipment.getStatus()).isEqualTo(from);
    }

    @Test
    @DisplayName("takeForDelivery: a delivery boy who also books keeps to his DRS")
    void takeForDeliveryRider() {
        Shipment shipment = takeable(ShipmentStatus.BOOKED, BOOKING_BRANCH);
        AuthenticatedUser rider = new AuthenticatedUser(CALLER, COMPANY, "r@test.com",
                Set.of("BOOKING_OPERATOR", Roles.DELIVERY_OPERATOR), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(rider, null, rider.authorities()));
        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId())).isInstanceOf(BusinessRuleException.class);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("takeForDelivery: a return to sender is refused")
    void takeForDeliveryRto() {
        Shipment shipment = takeable(ShipmentStatus.READY_FOR_MANIFEST, BOOKING_BRANCH);
        shipment.setRto(true);
        assertThatThrownBy(() -> service.takeForDelivery(shipment.getId())).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("takeForDelivery: already out for delivery, nothing changes (a repeated tap)")
    void takeForDeliveryTwice() {
        Shipment shipment = takeable(ShipmentStatus.OUT_FOR_DELIVERY, DELIVERY_BRANCH);
        assertThat(service.takeForDelivery(shipment.getId()).getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        verify(deliveryAssignmentRepository, never()).save(any());
    }

    // -------------------------------------------------------------------- assignOutForDelivery

    @Test
    @DisplayName("assignOutForDelivery refuses a shipment that is not IN_SCAN")
    void outForDeliveryRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("assignOutForDelivery: an RTO on its way back says so, not 'currently READY_FOR_MANIFEST' (759493)")
    void outForDeliveryRefusesAnRtoPlainly() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setRto(true);
        shipment.setDeliveryBranchId(shipment.getBookingBranchId());
        shipment.setNextLocationId(shipment.getBookingBranchId());
        shipment.setCurrentLocationId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.results()).singleElement().satisfies(o -> {
            assertThat(o.success()).isFalse();
            assertThat(o.message()).isEqualTo("Being returned to the sender (RTO): put it on a Load Sheet to its booking branch, not a DRS.");
        });
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    @Test
    @DisplayName("assignOutForDelivery creates a DeliveryAssignment and moves the shipment to OUT_FOR_DELIVERY")
    void outForDeliveryHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID deliveryUser = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), deliveryUser, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("createdRoleDrsWithOwnBranchDeliveryBoyProceeds: the boy comes from the lookup port, the DRS is made")
    void createdRoleDrsWithOwnBranchDeliveryBoyProceeds() {
        AuthenticatedUser created = new AuthenticatedUser(CALLER, COMPANY, "ops@test.com", Set.of("JYOTI_ROLE"), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(created, null, created.authorities()));
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID deliveryUser = UUID.randomUUID();
        when(userLookup.contactVisibleTo(deliveryUser, CALLER, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(deliveryUser, "Sanju", "9876543210")));
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), deliveryUser, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        org.mockito.Mockito.verify(userService, org.mockito.Mockito.never()).getById(any());
    }

    @Test
    @DisplayName("a created role's DRS of several shipments looks its branch up once, not once per shipment")
    void createdRoleDrsLooksUpBranchOnce() {
        AuthenticatedUser created = new AuthenticatedUser(CALLER, COMPANY, "ops@test.com", Set.of("JYOTI_ROLE"), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(created, null, created.authorities()));
        Shipment first = shipment(ShipmentStatus.IN_SCAN);
        Shipment second = shipment(ShipmentStatus.IN_SCAN);
        UUID deliveryUser = UUID.randomUUID();
        when(userLookup.contactVisibleTo(deliveryUser, CALLER, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(deliveryUser, "Sanju", "9876543210")));
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        for (Shipment s : List.of(first, second)) {
            when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
            when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.empty());
        }
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(first.getId(), second.getId()), deliveryUser, null, null, null);

        assertThat(result.successCount()).isEqualTo(2);
        org.mockito.Mockito.verify(userLookup, org.mockito.Mockito.times(1)).branchOf(CALLER, COMPANY);
    }

    @Test
    @DisplayName("startOwnDrs marks every row it makes as a self DRS")
    void ownDrsIsSelfMade() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        org.mockito.ArgumentCaptor<DeliveryAssignment> saved = org.mockito.ArgumentCaptor.forClass(DeliveryAssignment.class);
        when(deliveryAssignmentRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

        var result = service.startOwnDrs(List.of(shipment.getId()), CALLER, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(saved.getValue().isSelfMade()).isTrue();
    }

    @Test
    @DisplayName("an office DRS tells the delivery boy once, with the number of shipments that went out (push, IS019)")
    void officeDrsPublishesDrsAssignedOnce() {
        Shipment first = shipment(ShipmentStatus.IN_SCAN);
        Shipment second = shipment(ShipmentStatus.IN_SCAN);
        UUID missing = UUID.randomUUID();
        UUID boy = UUID.randomUUID();
        for (Shipment s : List.of(first, second)) {
            when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
            when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.empty());
        }
        when(shipmentRepository.findByIdWithinCompany(missing, COMPANY)).thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(first.getId(), second.getId(), missing), boy, null, null, null);

        org.mockito.ArgumentCaptor<Object> events = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        var drs = events.getAllValues().stream()
                .filter(com.courier.modules.shipment.application.event.DrsAssigned.class::isInstance)
                .map(com.courier.modules.shipment.application.event.DrsAssigned.class::cast).toList();
        assertThat(drs).hasSize(1);
        assertThat(drs.get(0).deliveryUserId()).isEqualTo(boy);
        assertThat(drs.get(0).shipmentCount()).isEqualTo(2);
        assertThat(drs.get(0).drsNumber()).isEqualTo(result.drsNumber());
        assertThat(drs.get(0).assignedBy()).isEqualTo(CALLER);
        assertThat(drs.get(0).companyId()).isEqualTo(COMPANY);
    }

    @Test
    @DisplayName("Make my DRS, or assigning to yourself, sends no DRS push")
    void selfAssignedDrsPublishesNoDrsAssigned() {
        Shipment own = shipment(ShipmentStatus.IN_SCAN);
        Shipment office = shipment(ShipmentStatus.IN_SCAN);
        for (Shipment s : List.of(own, office)) {
            when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
            when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.empty());
        }
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.startOwnDrs(List.of(own.getId()), CALLER, null).successCount()).isEqualTo(1);
        assertThat(service.assignOutForDelivery(List.of(office.getId()), CALLER, null, null, null).successCount()).isEqualTo(1);

        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.DrsAssigned.class));
    }

    @Test
    @DisplayName("a DRS where nothing went out sends no DRS push")
    void emptyDrsPublishesNoDrsAssigned() {
        UUID missing = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(missing, COMPANY)).thenReturn(Optional.empty());

        service.assignOutForDelivery(List.of(missing), UUID.randomUUID(), null, null, null);

        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.DrsAssigned.class));
    }

    @Test
    @DisplayName("an office DRS is not a self DRS, even when the parcel was on one before")
    void officeDrsClearsSelfMade() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        DeliveryAssignment before = DeliveryAssignment.builder().shipmentId(shipment.getId()).deliveryUserId(CALLER)
                .deliveryBranchId(DELIVERY_BRANCH).assignedAt(java.time.Instant.now()).drsNumber("DRS000001").selfMade(true).build();
        before.setId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(before));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(before.isSelfMade()).isFalse();
    }

    @Test
    @DisplayName("assignOutForDelivery delivers a local booking straight from its booking branch (Scan → Assign to Delivery)")
    void outForDeliveryLocalFromBookingBranch() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(any())).thenReturn(paymentMode(false));
        ShipmentCharge charge = org.mockito.Mockito.mock(ShipmentCharge.class);
        when(charge.getNetAmount()).thenReturn(new BigDecimal("120.00"));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(charge));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(shipment.getDeliveryBranchId()).isEqualTo(BOOKING_BRANCH);
        // To Pay: the booking branch, now its own delivery branch, takes on the freight as an in-scan there would.
        org.mockito.Mockito.verify(eventPublisher).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
    }

    @Test
    @DisplayName("assignOutForDelivery still refuses a booking that is on a loading sheet or routed to another branch")
    void outForDeliveryRefusesRoutedBooking() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(BOOKING_BRANCH); // deliveryBranchId = another branch
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    @Test
    @DisplayName("returnToSender before dispatch hands it straight back: RETURNED with the reason (Scan → Assign to RTO)")
    void returnBeforeDispatch() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(inv -> inv.getArgument(0));

        service.returnToSender(shipment.getId(), "Sender asked to take it back");

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.RETURNED);
        assertThat(shipment.isRto()).isTrue();
        assertThat(shipment.getRtoHandedTo()).isEqualTo("Asha Shah");
        assertThatThrownBy(() -> {
            Shipment other = shipment(ShipmentStatus.BOOKED);
            when(shipmentRepository.findByIdWithinCompany(other.getId(), COMPANY)).thenReturn(Optional.of(other));
            service.returnToSender(other.getId(), " ");
        }).isInstanceOf(BusinessRuleException.class).hasMessageContaining("why");
    }

    @Test
    @DisplayName("assignOutForDelivery hands shipments to a co-loader instead of a staff delivery boy; someone is required")
    void outForDeliveryByCoLoader() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID coLoader = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        org.mockito.ArgumentCaptor<DeliveryAssignment> saved = org.mockito.ArgumentCaptor.forClass(DeliveryAssignment.class);
        when(deliveryAssignmentRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, coLoader);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(saved.getValue().getCoLoaderId()).isEqualTo(coLoader);
        assertThat(saved.getValue().getDeliveryUserId()).isNull();
        org.mockito.Mockito.verify(coLoaderLookup).requireActive(coLoader);
        assertThatThrownBy(() -> service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("a co-loader or a vendor");
    }

    @Test
    @DisplayName("like a manifest, a DRS may name a delivery boy with an optional co-loader and vendor together")
    void outForDeliveryBoyWithCoLoaderAndVendor() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID boy = UUID.randomUUID();
        UUID coLoader = UUID.randomUUID();
        UUID vendorId = UUID.randomUUID();
        when(branchService.listActiveDirectory()).thenReturn(List.of(branchOf(vendorId, BranchType.PICKUP_DELIVERY_PARTNER)));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        org.mockito.ArgumentCaptor<DeliveryAssignment> saved = org.mockito.ArgumentCaptor.forClass(DeliveryAssignment.class);
        when(deliveryAssignmentRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), boy, null, null, null, coLoader, vendorId, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(saved.getValue().getDeliveryUserId()).isEqualTo(boy);
        assertThat(saved.getValue().getCoLoaderId()).isEqualTo(coLoader);
        assertThat(saved.getValue().getVendorBranchId()).isEqualTo(vendorId);
        verify(userService).getById(boy);
        verify(coLoaderLookup).requireActive(coLoader);
    }

    @Test
    @DisplayName("a DRS by a vendor records the vendor only: the parcel stays with its own delivery branch")
    void outForDeliveryByVendor() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID deliveryBranch = shipment.getDeliveryBranchId();
        UUID vendorId = UUID.randomUUID();
        Branch vendor = branchOf(vendorId, BranchType.PICKUP_DELIVERY_PARTNER);
        when(branchService.listActiveDirectory()).thenReturn(List.of(vendor));
        // Branch staff cannot load another branch: the vendor check must not need it.
        org.mockito.Mockito.lenient().when(branchService.getById(vendorId))
                .thenThrow(new com.courier.shared.exception.ResourceNotFoundException("Branch", vendorId));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        org.mockito.ArgumentCaptor<DeliveryAssignment> saved = org.mockito.ArgumentCaptor.forClass(DeliveryAssignment.class);
        when(deliveryAssignmentRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, null, vendorId, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(saved.getValue().getVendorBranchId()).isEqualTo(vendorId);
        assertThat(saved.getValue().getDeliveryUserId()).isNull();
        assertThat(saved.getValue().getCoLoaderId()).isNull();
        assertThat(saved.getValue().getDeliveryBranchId()).isEqualTo(deliveryBranch);
        assertThat(shipment.getDeliveryBranchId()).isEqualTo(deliveryBranch);

        // Back to a delivery boy: the vendor comes off.
        saved.getValue().reassign(UUID.randomUUID(), null, deliveryBranch);
        assertThat(saved.getValue().getVendorBranchId()).isNull();
    }

    @Test
    @DisplayName("a DRS vendor must be an active Pickup-Delivery Partner, also when a co-loader is named")
    void outForDeliveryVendorRefused() {
        List<UUID> ids = List.of(UUID.randomUUID());
        UUID plain = UUID.randomUUID();
        UUID closed = UUID.randomUUID();
        Branch plainBranch = branchOf(plain, BranchType.BRANCH);
        when(branchService.listActiveDirectory()).thenReturn(List.of(plainBranch));   // a closed vendor is not in it

        assertThatThrownBy(() -> service.assignOutForDelivery(ids, null, null, null, null, null, plain, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active vendor");
        assertThatThrownBy(() -> service.assignOutForDelivery(ids, null, null, null, null, null, closed, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active vendor");
        assertThatThrownBy(() -> service.assignOutForDelivery(ids, null, null, null, null, UUID.randomUUID(), closed, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("active vendor");
        verify(deliveryAssignmentRepository, never()).save(any());
    }

    private static Branch branchOf(UUID id, BranchType type) {
        Branch b = Branch.builder().branchName("Shree Vendor").branchType(type).build();
        b.setId(id);
        return b;
    }

    @Test
    @DisplayName("DRS With Forwarder No.: each number is saved on its shipment once it is out for delivery; bad input assigns nothing")
    void outForDeliveryWithForwarderNumbers() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID coLoader = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(shipmentRepository.findAllByCompanyIdAndIdIn(any(), any())).thenReturn(List.of(shipment));

        assertThatThrownBy(() -> service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, coLoader,
                java.util.Map.of(UUID.randomUUID(), "FW-1")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not on this DRS");
        assertThatThrownBy(() -> service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, coLoader,
                java.util.Map.of(shipment.getId(), "X".repeat(61))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("60");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);   // refused before assigning

        var result = service.assignOutForDelivery(List.of(shipment.getId()), null, null, null, null, coLoader,
                java.util.Map.of(shipment.getId(), "  FW-778  "));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(shipment.getForwarderNumber()).isEqualTo("FW-778");
    }

    // -------------------------------------------------------------------- deliver

    @Test
    @DisplayName("deliver refuses a shipment that is not OUT_FOR_DELIVERY")
    void deliverRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("OUT_FOR_DELIVERY");
    }

    @Test
    @DisplayName("deliver requires a receiver name")
    void deliverRequiresReceiverName() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand(" ", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("receiver name");
    }

    @Test
    @DisplayName("deliver closes the assignment and moves the shipment to DELIVERED")
    void deliverHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(assignment.getStatus()).isEqualTo(DeliveryAssignmentStatus.DELIVERED);
        assertThat(assignment.getReceiverName()).isEqualTo("Rahul Verma");
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
    }

    private Shipment partnerDelivery(boolean podApproved) {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setPodApproved(podApproved);
        shipment.setDeliveryPincode("411001");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId())).thenReturn(Branch.builder()
                .branchCode("PDP-1").branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER).build());
        return shipment;
    }

    @Test
    @DisplayName("a Pickup-Delivery Partner cannot mark a shipment delivered without a POD photo")
    void partnerDeliveryRequiresPod() {
        Shipment shipment = partnerDelivery(false);

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("POD photo is required");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("a partner delivery with a POD photo and an approved POD earns via the partner event, "
            + "not the branch DRS / weight commission")
    void partnerDeliveryPublishesPartnerEarning() {
        Shipment shipment = partnerDelivery(true);

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/photo.jpg"));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PartnerDeliveryEarned.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        assertThat(delivered.isCommissionCredited()).isTrue();
    }

    @Test
    @DisplayName("a partner delivery whose POD is not approved yet earns nothing until approval")
    void partnerDeliveryWaitsForPodApproval() {
        Shipment shipment = partnerDelivery(false);

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/photo.jpg"));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PartnerDeliveryEarned.class));
    }

    @Test
    @DisplayName("delivering a Direct Company Delivery shipment (no delivery branch) publishes none "
            + "of the delivery-branch-attributed money — no DRS charge, no weight commission, no COD debit")
    void deliverOnDirectDeliverySkipsAllDeliveryBranchMoney() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setDeliveryBranchId(null);
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build()));

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(branchService, never()).getById(isNull());
    }

    @Test
    @DisplayName("delivering a Direct Company Delivery PAID shipment credits the booking branch's "
            + "own commission here, since it never got a real in-scan to credit it at")
    void deliverOnDirectDeliveryCreditsCollectAtBookingCommission() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setDeliveryBranchId(null);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.instantCommissionOf(shipment.getBookingBranchId())).thenReturn(true);

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.InScanCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(shipment.getBookingBranchId());
    }

    @Test
    @DisplayName("deliver publishes a DRS charge debit event for the delivery branch, "
            + "drsChargePerQty * total item quantity — once POD is already approved")
    void deliverPublishesDrsChargeEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering; see
        // deliverDoesNotPublishCommissionEventsWhenPodNotApproved for the gate itself.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00")).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        ShipmentItem.builder().quantity(2).build(),
                        ShipmentItem.builder().quantity(1).build()));

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DrsChargeApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().drsCharge()).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("deliver publishes a weight-based delivery commission event, rate * "
            + "max(chargeable weight, branch's minimum chargeable weight)")
    void deliverPublishesDeliveryWeightCommissionEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        // shipment's own chargeableWeight is 5.000 (see shipment()) — below the branch's
        // 10.00 kg floor, so the floor, not the actual weight, drives the amount.
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .deliveryCommissionRatePerKg(new BigDecimal("1.50"))
                        .deliveryCommissionMinWeightKg(new BigDecimal("10.00")).build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DeliveryWeightCommissionApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().amount()).isEqualByComparingTo("15.0000");
    }

    @Test
    @DisplayName("deliver publishes a wallet-debit event for the delivery branch for a real COD "
            + "(cash-on-delivery) payment mode")
    void deliverCollectAtDeliveryPublishesCodEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.CodCollectedAtDelivery.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().netAmount()).isEqualByComparingTo("450.0000");
        // a counter COD booking collects its freight for the company: nothing goes to a customer's wallet
        verify(eventPublisher, org.mockito.Mockito.never()).publishEvent(any(ShipmentEvent.CodCollectedForCustomer.class));
    }

    @Test
    @DisplayName("a portal COD shipment debits the delivery branch its COD amount (not the freight) and pays it into the customer's wallet")
    void portalCodGoesToTheCustomersWallet() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        UUID customer = UUID.randomUUID();
        shipment.setBusinessCustomerId(customer);
        shipment.setCodAmount(new BigDecimal("1250.00"));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().netAmount(new BigDecimal("118.00")).build()));
        when(branchService.getById(shipment.getDeliveryBranchId())).thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH)).thenReturn(Branch.builder().branchCode("MUMBAI").build());

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null));

        var branchDebit = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.CodCollectedAtDelivery.class);
        verify(eventPublisher).publishEvent(branchDebit.capture());
        assertThat(branchDebit.getValue().netAmount()).isEqualByComparingTo("1250.00");
        var customerCredit = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.CodCollectedForCustomer.class);
        verify(eventPublisher).publishEvent(customerCredit.capture());
        assertThat(customerCredit.getValue().customerId()).isEqualTo(customer);
        assertThat(customerCredit.getValue().amount()).isEqualByComparingTo("1250.00");
        assertThat(shipment.getCodCollectedAt()).isNotNull();
    }

    @Test
    @DisplayName("deliver does NOT publish CodCollectedAtDelivery for TO_PAY — its freight was "
            + "already debited earlier, at in-scan")
    void deliverSkipsCodEventForToPay() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
    }

    @Test
    @DisplayName("delivering a TO_PAY/COD shipment credits the booking branch's own commission "
            + "(not the company's) once payment is actually collected, when instantCommission is on")
    void deliverCollectAtDeliveryPublishesCommissionWhenInstant() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(true).build());
        when(branchService.instantCommissionOf(BOOKING_BRANCH)).thenReturn(true);

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DeliveryCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        // commissionOnBasicFreight (10) + branchCommissionOnOtherAmount (5), never the
        // company's own cut.
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
    }

    @Test
    @DisplayName("delivering a TO_PAY/COD shipment publishes no commission when the booking "
            + "branch has instantCommission off")
    void deliverCollectAtDeliverySkipsCommissionWhenNotInstant() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(false).build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
    }

    @Test
    @DisplayName("deliver publishes no delivery commission at all (DRS, weight, or booking-branch "
            + "commission) when POD hasn't been approved yet — commission crediting is gated on "
            + "podApproved (2026-09-08), not just DELIVERED")
    void deliverDoesNotPublishCommissionEventsWhenPodNotApproved() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // podApproved defaults false — this shipment has never had a POD run against it.
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00"))
                        .deliveryCommissionRatePerKg(new BigDecimal("1.50"))
                        .deliveryCommissionMinWeightKg(new BigDecimal("10.00")).build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(true).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(2).build()));

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
        assertThat(shipment.isCommissionCredited()).isFalse();
    }

    @Test
    @DisplayName("markPodApproved credits delivery commission for an already-DELIVERED shipment "
            + "that had no POD approved at delivery time")
    void markPodApprovedCreditsCommissionForAlreadyDeliveredShipment() {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00"))
                        .deliveryCommissionRatePerKg(BigDecimal.ZERO)
                        .deliveryCommissionMinWeightKg(BigDecimal.ZERO).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(3).build()));

        service.markPodApproved(shipment.getId());

        assertThat(shipment.isPodApproved()).isTrue();
        assertThat(shipment.isCommissionCredited()).isTrue();
        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DrsChargeApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().drsCharge()).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("markPodApproved is idempotent — a second call for an already-credited shipment "
            + "publishes nothing more")
    void markPodApprovedIsIdempotent() {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        shipment.setPodApproved(true);
        shipment.setCommissionCredited(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.markPodApproved(shipment.getId());

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
    }

    @Test
    @DisplayName("markPodApproved on a not-yet-delivered shipment only sets the flag — no commission "
            + "to credit until it's actually delivered")
    void markPodApprovedOnUndeliveredShipmentOnlySetsFlag() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.markPodApproved(shipment.getId());

        assertThat(shipment.isPodApproved()).isTrue();
        assertThat(shipment.isCommissionCredited()).isFalse();
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
    }

    @Test
    @DisplayName("deliver records signature/photo urls as POD ShipmentAsset rows, not on the assignment")
    void deliverRecordsPodAssets() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand(
                "Rahul Verma", "Left at gate", "1234", "https://x/sig.png", "https://x/photo.png"));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentAsset.class);
        verify(shipmentAssetRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(ShipmentAsset::getKind)
                .containsExactlyInAnyOrder("SIGNATURE", "PHOTO");
        assertThat(captor.getAllValues()).allMatch(a -> a.getAssetType() == ShipmentAssetType.POD);
    }

    @Test
    @DisplayName("deliver keeps every extra POD photo as its own row, once each, skipping blanks and the main photo")
    void deliverRecordsMorePhotos() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand("Rahul Verma", null, null, null,
                "https://x/1.png", null, null, null, null, null, null,
                java.util.Arrays.asList("https://x/2.png", " ", null, "https://x/1.png", "https://x/3.png", "https://x/2.png")));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentAsset.class);
        verify(shipmentAssetRepository, org.mockito.Mockito.times(3)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(ShipmentAsset::getAssetUrl)
                .containsExactly("https://x/1.png", "https://x/2.png", "https://x/3.png");
        assertThat(captor.getAllValues()).allMatch(a -> "PHOTO".equals(a.getKind()) && a.getAssetType() == ShipmentAssetType.POD);
    }

    // -------------------------------------------------------------------- POD upload

    @Test
    @DisplayName("uploadPodFile refuses a kind other than PHOTO/SIGNATURE")
    void uploadPodFileRefusesUnknownKind() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "proof.jpg", "image/jpeg", "VIDEO")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("kind");
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadPodFile refuses a file extension outside the accepted set")
    void uploadPodFileRefusesUnacceptedExtension() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "proof.exe", "application/octet-stream", "PHOTO")))
                .isInstanceOf(BusinessRuleException.class);
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadPodFile stores the file and returns the URL the port hands back")
    void uploadPodFileHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(fileStoragePort.upload(any())).thenReturn(
                new FileStoragePort.StoredFile("https://bucket.s3.amazonaws.com/pod/x.jpg", "pod/x.jpg"));

        String url = service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1, 2, 3}, "photo.JPG", "image/jpeg", "photo"));

        assertThat(url).isEqualTo("https://bucket.s3.amazonaws.com/pod/x.jpg");
        var captor = org.mockito.ArgumentCaptor.forClass(FileStoragePort.UploadRequest.class);
        verify(fileStoragePort).upload(captor.capture());
        assertThat(captor.getValue().keyPrefix()).isEqualTo("pod");
        assertThat(captor.getValue().filename()).contains(shipment.getId().toString()).endsWith(".jpg");
    }

    @Test
    @DisplayName("uploadPodFile surfaces the port's refusal when no storage backend is configured")
    void uploadPodFileBubblesUnconfiguredStorage() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(fileStoragePort.upload(any()))
                .thenThrow(new BusinessRuleException("File upload is not available: no storage backend is configured."));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "photo.jpg", "image/jpeg", "PHOTO")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no storage backend");
    }

    // -------------------------------------------------------------------- timeline

    @Test
    @DisplayName("timeline reports every named step, completed only for statuses actually reached")
    void timelineMarksCompletedSteps() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of());

        var steps = service.timeline(shipment.getId());

        assertThat(steps).hasSize(6);
        assertThat(steps).allMatch(s -> !s.completed());
    }

    private static com.courier.modules.shipment.domain.ShipmentStatusHistory line(ShipmentStatus previous, ShipmentStatus status,
                                                                                   String remarks, int hour) {
        return com.courier.modules.shipment.domain.ShipmentStatusHistory.builder().previousStatus(previous).status(status)
                .remarks(remarks).changedAt(java.time.Instant.parse("2026-12-20T00:00:00Z").plusSeconds(3600L * hour)).build();
    }

    private List<ShipmentStatus> completedSteps(ShipmentStatus now, List<com.courier.modules.shipment.domain.ShipmentStatusHistory> lines) {
        Shipment shipment = shipment(now);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(lines);
        return service.timeline(shipment.getId()).stream().filter(s -> s.completed()).map(s -> s.status()).toList();
    }

    @Test
    @DisplayName("timeline: taken off a loading sheet and put on another is not received, and its dispatch is still to come")
    void timelineIgnoresARemovalFromALoadingSheet() {
        var imported = line(null, ShipmentStatus.IN_SCAN, "Imported from the old software", 1);
        var first = line(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, "Sent on from this branch: added to manifest", 2);
        var removed = line(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.IN_SCAN,
                "Removed from manifest, back at this branch for delivery", 3);
        var second = line(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, "Sent on from this branch: added to manifest", 4);

        assertThat(completedSteps(ShipmentStatus.IN_SCAN, List.of(imported, first, removed))).containsExactly(ShipmentStatus.IN_SCAN);
        assertThat(completedSteps(ShipmentStatus.MANIFEST_CREATED, List.of(imported, first, removed, second)))
                .containsExactly(ShipmentStatus.MANIFEST_CREATED);
    }

    @Test
    @DisplayName("timeline: a normal trip keeps every step it reached")
    void timelineKeepsANormalTrip() {
        assertThat(completedSteps(ShipmentStatus.DELIVERED, List.of(line(null, ShipmentStatus.BOOKED, null, 1),
                line(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, null, 2),
                line(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, null, 3),
                line(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, "In scan", 4),
                line(ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, null, 5),
                line(ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED, null, 6)))).hasSize(6);
    }

    // ---------------------------------------------------------------------- helpers

    private static Shipment shipment(ShipmentStatus status) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("SHP2607300000001")
                .trackingNumber("AWB" + UUID.randomUUID().toString().substring(0, 12))
                .bookingDate(LocalDate.of(2026, 7, 30))
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(DELIVERY_BRANCH)
                .pickupPincode("411001")
                .deliveryPincode("400008")
                .senderName("Asha Shah")
                .senderAddress("221B Baker Street, Pune")
                .senderContact("9876543210")
                .receiverName("Rahul Verma")
                .receiverAddress("12 MG Road, Mumbai")
                .receiverContact("9876500000")
                .serviceTypeId(UUID.randomUUID())
                .packageTypeId(UUID.randomUUID())
                .paymentModeId(UUID.randomUUID())
                .actualWeight(new BigDecimal("5.000"))
                .volumetricWeight(BigDecimal.ZERO)
                .chargeableWeight(new BigDecimal("5.000"))
                .numberOfPackages(1)
                .status(status)
                .build();
        shipment.setId(UUID.randomUUID());
        shipment.setCompanyId(COMPANY);
        shipment.setVersion(0L);
        return shipment;
    }

    /** {@code collectAtBooking=false} here means collect-at-delivery generically — in
     *  practice this is a TO_PAY-shaped mode ({@code cashOnDelivery} left false). Use
     *  {@link #codPaymentMode()} for a real cash-on-delivery mode. */
    private static PaymentMode paymentMode(boolean collectAtBooking) {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode(collectAtBooking ? "PAID" : "TO_PAY");
        paymentMode.setCollectAtBooking(collectAtBooking);
        paymentMode.setCollectAtDelivery(!collectAtBooking);
        return paymentMode;
    }

    /** A real cash-on-delivery mode — collects at delivery, and {@code cashOnDelivery} is
     *  the consignee's amount, not the freight. */
    private static PaymentMode codPaymentMode() {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode("COD");
        paymentMode.setCollectAtDelivery(true);
        paymentMode.setCashOnDelivery(true);
        return paymentMode;
    }

    static com.courier.modules.charge.domain.CustomerBookingSettingRepository bookingSettingsMock() {
        return org.mockito.Mockito.mock(com.courier.modules.charge.domain.CustomerBookingSettingRepository.class);
    }
}
