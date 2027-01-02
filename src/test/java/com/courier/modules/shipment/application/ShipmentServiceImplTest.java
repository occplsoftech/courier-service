package com.courier.modules.shipment.application;

import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.Route;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.MonthlyShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shipment Booking rules, with every collaborator mocked — mirrors
 * {@code rate.application.RateServiceImplTest} / {@code customer.application
 * .CustomerServiceImplTest}'s shape. This module orchestrates other modules rather than
 * re-deciding their own rules, so most fixtures here are stand-ins the Pricing Engine (or
 * Master) is trusted to have already validated in its own test suite. Sender/receiver are
 * plain text (V18) — no Customer module mock is wired in here any more. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();
    private static final UUID CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID SERVICE_TYPE = UUID.randomUUID();
    private static final UUID PACKAGE_TYPE = UUID.randomUUID();
    private static final UUID PAYMENT_MODE = UUID.randomUUID();
    private static final String PICKUP_PINCODE = "411001";
    private static final String DELIVERY_PINCODE = "400008";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentItemRepository itemRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private ShipmentDocumentRepository documentRepository;
    @Mock private DeliveryAssignmentRepository deliveryAssignmentRepository;
    @Mock private MonthlyShipmentNumberRepository monthlyShipmentNumberRepository;
    @Mock private CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.CompanyDrsSequenceRepository companyDrsSequenceRepository;
    @Mock private com.courier.modules.company.application.UserService userService;
    @Mock private com.courier.modules.company.application.BranchService branchService;
    @Mock private com.courier.modules.shipment.domain.BranchLookupPort branchLookup;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.crossing.application.CrossingService crossingService;
    @Mock private com.courier.modules.support.application.TicketService ticketService;
    @Mock private com.courier.modules.support.application.TicketCategoryService ticketCategoryService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private FreightCalculationService freightCalculationService;
    @Mock private com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private com.courier.modules.master.domain.PaymentModeRepository paymentModeRepository;
    @Mock private com.courier.modules.master.domain.ServiceTypeRepository serviceTypeRepository;
    @Mock private com.courier.modules.master.domain.PackageTypeRepository packageTypeRepository;
    @Mock private RateService rateService;
    @Mock private RouteService routeService;
    @Mock private PricingEngine pricingEngine;
    @Mock private WalletService walletService;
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
    @Mock private com.courier.modules.pod.domain.PodVerificationRepository podVerificationRepository;
    @Mock private com.courier.modules.shipment.domain.UserLookupPort userLookup;

    private final com.courier.modules.shipment.application.ShipmentPaymentService shipmentPaymentService =
            org.mockito.Mockito.mock(com.courier.modules.shipment.application.ShipmentPaymentService.class);
    private final com.courier.modules.manifest.application.CoLoaderService coLoaderLookup =
            org.mockito.Mockito.mock(com.courier.modules.manifest.application.CoLoaderService.class);
    private ShipmentServiceImpl service;
    private final com.courier.modules.shipment.domain.DeliveryCollectionRepository deliveryCollections =
            mock(com.courier.modules.shipment.domain.DeliveryCollectionRepository.class);
    private final com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver collectionGateways =
            mock(com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver.class);
    private final com.courier.modules.finance.application.payment.PaymentGatewayPort collectionGateway =
            mock(com.courier.modules.finance.application.payment.PaymentGatewayPort.class);

    private final com.courier.modules.charge.domain.BookingChargeRateRepository bookingChargeRates =
            mock(com.courier.modules.charge.domain.BookingChargeRateRepository.class);
    private final com.courier.modules.charge.domain.CustomerBookingSettingRepository bookingSettings =
            mock(com.courier.modules.charge.domain.CustomerBookingSettingRepository.class);
    private final com.courier.modules.charge.domain.ShipmentBookingChargeRepository bookingChargeLines =
            mock(com.courier.modules.charge.domain.ShipmentBookingChargeRepository.class);

    @BeforeEach
    void setUp() {
        service = new ShipmentServiceImpl(shipmentRepository, itemRepository, chargeRepository,
                historyRepository, documentRepository, deliveryAssignmentRepository,
                monthlyShipmentNumberRepository, companyShipmentSequenceRepository, companyDrsSequenceRepository,
                serviceTypeService, packageTypeService, paymentModeService,
                rateService, routeService, pricingEngine, new PricingProperties(), walletService,
                userService, branchService, branchLookup, paymentModeRepository, serviceTypeRepository, packageTypeRepository, customerService, crossingService, ticketService, ticketCategoryService,
                ewayBillService, freightCalculationService,
                applicableChargesCalculator,
                new com.courier.modules.charge.application.BookingChargeServiceImpl(bookingChargeRates, bookingChargeLines,
                        bookingSettings,
                        org.mockito.Mockito.mock(com.courier.modules.customer.application.CustomerPortalLookup.class), auditService,
                        new com.fasterxml.jackson.databind.ObjectMapper()),
                auditService, eventPublisher, fileStoragePort, shipmentAssetRepository,
                deliveryDispatchOtpRepository, passwordEncoder, companySettingsService, communicationSettingService,
                smsProvider, objectMapper, shipmentPaymentService, coLoaderLookup, podVerificationRepository, userLookup,
                new DeliveryCollectionService(deliveryCollections, shipmentRepository, chargeRepository,
                        deliveryAssignmentRepository, paymentModeService, collectionGateways, walletService, auditService,
                        paymentModeRepository, org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class)));
        when(collectionGateways.resolve(any())).thenReturn(collectionGateway);
        when(collectionGateway.name()).thenReturn("RAZORPAY");
        when(deliveryCollections.save(any())).thenAnswer(i -> i.getArgument(0));

        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.COMPANY_ADMIN);

        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        when(monthlyShipmentNumberRepository.next(any())).thenReturn(1L);
        when(companyShipmentSequenceRepository.nextValue()).thenReturn(1L);
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE").build());
        when(itemRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(chargeRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(historyRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        when(serviceTypeService.getById(SERVICE_TYPE)).thenReturn(serviceType(2));
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType(null));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(false));

        PricingResult defaultPricing = pricingResult(new BigDecimal("136.00"));
        when(pricingEngine.calculate(any())).thenReturn(defaultPricing);

        // Matches defaultPricing's own freight (100.00) / odaCharge (ZERO) so the freight
        // and ODA deltas net to zero — every pre-existing net-amount/commission assertion
        // below stays valid without needing to know about District Level Freight at all.
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        // To-Pay charge zeroed here so the many TO_PAY-mode tests below keep their own,
        // charge-unrelated expectations; the To-Pay charge tests set it explicitly.
        // POD photo required on here, so the delivery-person POD tests below keep the strict rule; the
        // "not required" tests switch it off with podPhotoOptional().
        when(companySettingsService.get())
                .thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                        .toPayCharge(BigDecimal.ZERO).podPhotoRequired(true).build());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------- create

    @Test
    @DisplayName("customer series: code + running number (VIWA1, VIWA2…), a number already used is skipped; no or too long a code gives none")
    void customerSeriesNumbers() {
        var seq = org.mockito.Mockito.mock(com.courier.modules.shipment.domain.CustomerShipmentSequenceRepository.class);
        when(seq.nextValue()).thenReturn(1L, 2L, 3L);
        service.setCustomerShipmentSequences(seq);
        UUID customer = UUID.randomUUID();
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, "VIWA2")).thenReturn(true);

        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, " viwa ")).isEqualTo("VIWA1");
        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "VIWA")).isEqualTo("VIWA3");
        verify(seq, org.mockito.Mockito.times(3)).advance(any());

        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, null)).isNull();
        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "X".repeat(30))).isNull();
    }

    @Test
    @DisplayName("customer series for OCCPL0013: OCCPL00131, OCCPL00132, OCCPL00133 … OCCPL001310, no padding")
    void customerSeriesOccpl0013() {
        var seq = org.mockito.Mockito.mock(com.courier.modules.shipment.domain.CustomerShipmentSequenceRepository.class);
        when(seq.nextValue()).thenReturn(1L, 2L, 3L, 10L);
        service.setCustomerShipmentSequences(seq);
        UUID customer = UUID.randomUUID();

        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "OCCPL0013")).isEqualTo("OCCPL00131");
        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "OCCPL0013")).isEqualTo("OCCPL00132");
        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "OCCPL0013")).isEqualTo("OCCPL00133");
        assertThat(service.nextCustomerShipmentNumber(COMPANY, customer, "OCCPL0013")).isEqualTo("OCCPL001310");
    }

    @Test
    @DisplayName("portal booking: the item is named with the Package Description and counts every package; blank means Package")
    void portalItemCarriesThePackageDescription() {
        UUID branch = UUID.randomUUID();
        when(branchLookup.findBranch(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(branch, "PUN", "Pune", true)));
        // the branch's counter settings: company service charge 10%, branch 20% of the remaining freight
        when(branchLookup.findCommissionRates(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.CommissionRates(BigDecimal.TEN, new BigDecimal("20"), new BigDecimal("30"))));
        PaymentMode paid = paymentMode(true);
        paid.setCompanyId(COMPANY);
        PaymentMode toPay = paymentMode(false);
        toPay.setCompanyId(COMPANY);
        when(paymentModeRepository.findAll()).thenReturn(List.of(paid, toPay));
        ServiceType surface = serviceType(2);
        surface.setCompanyId(COMPANY);
        when(serviceTypeRepository.findAll()).thenReturn(List.of(surface));
        PackageType box = packageType(null);
        box.setCompanyId(COMPANY);
        when(packageTypeRepository.findAll()).thenReturn(List.of(box));

        java.util.function.BiFunction<String, Integer, com.courier.modules.shipment.application.command.PortalShipmentCommand> cmd = (desc, pkgs) ->
                new com.courier.modules.shipment.application.command.PortalShipmentCommand(branch, UUID.randomUUID(), "ref-1",
                "411016", "411004", "Acme", "12 MG Road", "9800000001", "Ravi", "5 Park St", "9800000002", "Pune", "Pune",
                "PAID", "OCCPL_STD", desc, new BigDecimal("2000"), pkgs, new BigDecimal("6"), new BigDecimal("6"),
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("150"), BigDecimal.ZERO, new BigDecimal("10"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("28.80"), BigDecimal.ZERO, new BigDecimal("189"), null);
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentItem> item =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentItem.class);

        service.createFromPortalBooking(cmd.apply(" Cricket balls ", 3));
        service.createFromPortalBooking(cmd.apply(" ", 1));

        verify(itemRepository, org.mockito.Mockito.times(2)).save(item.capture());
        assertThat(item.getAllValues().get(0).getItemName()).isEqualTo("Cricket balls");
        assertThat(item.getAllValues().get(0).getQuantity()).isEqualTo(3);
        assertThat(item.getAllValues().get(0).getWeight()).isEqualByComparingTo("6");   // the whole parcel's weight
        assertThat(item.getAllValues().get(0).getDeclaredValue()).isEqualByComparingTo("2000");
        assertThat(item.getAllValues().get(1).getItemName()).isEqualTo("Package");
    }

    @Test
    @DisplayName("portal booking: a parcel is filed under the general Non Document type (not LAPTOP), a document under Document")
    void portalBookingPicksTheGeneralPackageType() {
        UUID branch = UUID.randomUUID();
        when(branchLookup.findBranch(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(branch, "PUN", "Pune", true)));
        PaymentMode paid = paymentMode(true);
        paid.setCompanyId(COMPANY);
        when(paymentModeRepository.findAll()).thenReturn(List.of(paid));
        ServiceType surface = serviceType(2);
        surface.setCompanyId(COMPANY);
        when(serviceTypeRepository.findAll()).thenReturn(List.of(surface));
        PackageType laptop = named("LAPTOP", "Laptop", false);
        PackageType nonDoc = named("NONDOC", "Non Document", false);
        PackageType doc = named("DOC", "Document", true);
        for (PackageType t : List.of(laptop, nonDoc, doc)) {
            t.setCompanyId(COMPANY);
            t.setId(UUID.randomUUID());
        }
        when(packageTypeRepository.findAll()).thenReturn(List.of(laptop, nonDoc, doc));

        java.util.function.Function<Boolean, com.courier.modules.shipment.application.command.PortalShipmentCommand> cmd = document ->
                new com.courier.modules.shipment.application.command.PortalShipmentCommand(branch, UUID.randomUUID(), "ref-1",
                "411016", "411004", "Acme", "12 MG Road", "9800000001", "Ravi", "5 Park St", "9800000002", "Pune", "Pune",
                "PAID", "OCCPL_STD", "Papers", new BigDecimal("200"), 1, new BigDecimal("0.5"), new BigDecimal("0.5"),
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, new BigDecimal("50"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("9"), BigDecimal.ZERO, new BigDecimal("59"), null, false, null, false,
                null, document);

        Shipment parcel = service.createFromPortalBooking(cmd.apply(false));
        Shipment papers = service.createFromPortalBooking(cmd.apply(true));

        assertThat(parcel.getPackageTypeId()).isEqualTo(nonDoc.getId());
        assertThat(parcel.getShipmentType()).isEqualTo(com.courier.modules.shipment.domain.ShipmentType.NON_DOCUMENT);
        assertThat(papers.getPackageTypeId()).isEqualTo(doc.getId());
        assertThat(papers.getShipmentType()).isEqualTo(com.courier.modules.shipment.domain.ShipmentType.DOCUMENT);
        // quoted at 0.5 kg: a parcel is kept at the next full kg, a document at its grams
        assertThat(parcel.getChargeableWeight()).isEqualByComparingTo("1");
        assertThat(papers.getChargeableWeight()).isEqualByComparingTo("0.5");
    }

    @Test
    @DisplayName("package type for a booking without one: Non Document / Parcel by code or name, else the old order")
    void bookingPackageTypeChoice() {
        PackageType laptop = named("LAPTOP", "Laptop", false);
        PackageType parcel = named("PCL", "Parcel", false);
        PackageType nonDoc = named("ND", "Non-Document", false);
        PackageType doc = named("DOCS", "Documents", true);
        PackageType box = named("BOX", "Box", false);

        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(laptop, parcel, doc), false)).contains(parcel);
        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(laptop, nonDoc, parcel, doc), false)).contains(nonDoc);
        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(laptop, box, doc), false)).contains(box);   // old order: by code
        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(laptop, nonDoc, doc), true)).contains(doc);
        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(laptop, nonDoc), true)).contains(laptop);   // no document type
        assertThat(ShipmentServiceImpl.bookingPackageType(List.of(), false)).isEmpty();
    }

    private static PackageType named(String code, String name, boolean document) {
        PackageType t = new PackageType();
        t.setCode(code);
        t.setName(name);
        t.setDocumentType(document);
        return t;
    }

    @Test
    @DisplayName("portal booking with the customer's own shipment number: issued with it; a number in use is refused")
    void portalBookingWithOwnShipmentNumber() {
        UUID branch = UUID.randomUUID();
        when(branchLookup.findBranch(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(branch, "PUN", "Pune", true)));
        // the branch's counter settings: company service charge 10%, branch 20% of the remaining freight
        when(branchLookup.findCommissionRates(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.CommissionRates(BigDecimal.TEN, new BigDecimal("20"), new BigDecimal("30"))));
        PaymentMode paid = paymentMode(true);
        paid.setCompanyId(COMPANY);
        PaymentMode toPay = paymentMode(false);
        toPay.setCompanyId(COMPANY);
        when(paymentModeRepository.findAll()).thenReturn(List.of(paid, toPay));
        ServiceType surface = serviceType(2);
        surface.setCompanyId(COMPANY);
        when(serviceTypeRepository.findAll()).thenReturn(List.of(surface));
        PackageType box = packageType(null);
        box.setCompanyId(COMPANY);
        when(packageTypeRepository.findAll()).thenReturn(List.of(box));

        java.util.function.Function<String, com.courier.modules.shipment.application.command.PortalShipmentCommand> cmd = no ->
                new com.courier.modules.shipment.application.command.PortalShipmentCommand(branch, UUID.randomUUID(), "ref-1",
                "411016", "411004", "Acme", "12 MG Road", "9800000001", "Ravi", "5 Park St", "9800000002", "Pune", "Pune",
                "PAID", "OCCPL_STD", "Garments", new BigDecimal("2000"), 1, new BigDecimal("3"), new BigDecimal("3"),
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("150"), BigDecimal.ZERO, new BigDecimal("10"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("28.80"), BigDecimal.ZERO, new BigDecimal("189"), null, false, null, false, no);

        assertThat(service.createFromPortalBooking(cmd.apply(" VIWA/0001 ")).getShipmentNumber()).isEqualTo("VIWA/0001");

        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, "VIWA/0002")).thenReturn(true);
        assertThatThrownBy(() -> service.createFromPortalBooking(cmd.apply("VIWA/0002")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already in use");
        assertThat(service.isShipmentNumberInUse(COMPANY, "VIWA/0002")).isTrue();
        assertThat(service.isShipmentNumberInUse(COMPANY, " ")).isFalse();
    }

    @Test
    @DisplayName("Forwarding No. from the shipment page: trimmed and saved with an activity line; blank clears; not on a cancelled shipment")
    void setForwarderNumber() {
        Shipment s = Shipment.builder().shipmentNumber("PUN-7").status(ShipmentStatus.IN_SCAN)
                .bookingBranchId(BOOKING_BRANCH).build();
        s.setId(UUID.randomUUID()); s.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(shipmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.setForwarderNumber(s.getId(), "  CL-55871 ");
        assertThat(s.getForwarderNumber()).isEqualTo("CL-55871");
        org.mockito.Mockito.verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_UPDATED),
                any(String.class), org.mockito.ArgumentMatchers.eq(s.getId()),
                org.mockito.ArgumentMatchers.argThat((java.util.Map<String, Object> m) -> "CL-55871".equals(m.get("forwarderNumber"))));

        service.setForwarderNumber(s.getId(), "CL-55871");   // unchanged: no second activity line
        org.mockito.Mockito.verify(auditService, org.mockito.Mockito.times(1)).record(any(com.courier.shared.audit.domain.AuditAction.class), any(String.class), any(UUID.class), org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>any());

        service.setForwarderNumber(s.getId(), "   ");
        assertThat(s.getForwarderNumber()).isNull();

        assertThatThrownBy(() -> service.setForwarderNumber(s.getId(), "x".repeat(61))).isInstanceOf(BusinessRuleException.class);
        s.setStatus(ShipmentStatus.CANCELLED);
        assertThatThrownBy(() -> service.setForwarderNumber(s.getId(), "CL-1")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cancelled");
    }

    @Test
    @DisplayName("Edit Description from the shipment page: every item renamed, audited with the old one; blank, too long or cancelled refused")
    void setDescription() {
        Shipment s = Shipment.builder().shipmentNumber("PUN-8").status(ShipmentStatus.DELIVERED)
                .bookingBranchId(BOOKING_BRANCH).build();
        s.setId(UUID.randomUUID()); s.setCompanyId(COMPANY);
        var a = com.courier.modules.shipment.domain.ShipmentItem.builder().shipmentId(s.getId()).itemName("Parcel")
                .weight(java.math.BigDecimal.ONE).build();
        var b = com.courier.modules.shipment.domain.ShipmentItem.builder().shipmentId(s.getId()).itemName("Box")
                .weight(java.math.BigDecimal.ONE).build();
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(itemRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(a, b));
        when(itemRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        service.setDescription(s.getId(), "  Mobile   accessories ");
        assertThat(a.getItemName()).isEqualTo("Mobile accessories");
        assertThat(b.getItemName()).isEqualTo("Mobile accessories");
        org.mockito.Mockito.verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_UPDATED),
                any(String.class), org.mockito.ArgumentMatchers.eq(s.getId()),
                org.mockito.ArgumentMatchers.argThat((java.util.Map<String, Object> m) -> "Mobile accessories".equals(m.get("description"))
                        && "Parcel, Box".equals(m.get("previousDescription"))));

        service.setDescription(s.getId(), "Mobile accessories");   // unchanged: no second audit line
        org.mockito.Mockito.verify(auditService, org.mockito.Mockito.times(1)).record(any(com.courier.shared.audit.domain.AuditAction.class), any(String.class), any(UUID.class), org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>any());

        assertThatThrownBy(() -> service.setDescription(s.getId(), "  ")).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.setDescription(s.getId(), "x".repeat(151))).isInstanceOf(BusinessRuleException.class);
        s.setStatus(ShipmentStatus.CANCELLED);
        assertThatThrownBy(() -> service.setDescription(s.getId(), "Books")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cancelled");
    }

    @Test
    @DisplayName("Edit DRS: an undelivered parcel comes off the run (back to IN_SCAN); a delivered one cannot; a parcel joins the same run")
    void editDrs() {
        UUID boy = UUID.randomUUID();
        Shipment out = Shipment.builder().shipmentNumber("PUN-1").status(ShipmentStatus.OUT_FOR_DELIVERY)
                .bookingBranchId(BOOKING_BRANCH).deliveryBranchId(DELIVERY_BRANCH).build();
        out.setId(UUID.randomUUID()); out.setCompanyId(COMPANY);
        var a = com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(out.getId()).drsNumber("DRS000009")
                .deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(boy).assignedAt(java.time.Instant.parse("2026-11-27T05:00:00Z")).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(out.getId(), COMPANY)).thenReturn(Optional.of(a));
        when(shipmentRepository.findByIdWithinCompany(out.getId(), COMPANY)).thenReturn(Optional.of(out));
        when(shipmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.removeFromDrs("DRS000001", out.getId())).isInstanceOf(BusinessRuleException.class);
        service.removeFromDrs("DRS000009", out.getId());
        assertThat(out.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(a.isDeleted()).isTrue();

        // Back onto the same run: same number, same delivery boy, same day.
        a.restore();
        when(deliveryAssignmentRepository.findByDrsNumberWithinCompany(COMPANY, "DRS000009")).thenReturn(List.of(a));
        a.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED);
        var r = service.addToDrs("DRS000009", List.of(out.getId()));
        assertThat(r.results().get(0).success()).isTrue();
        assertThat(out.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(a.getDeliveryUserId()).isEqualTo(boy);
        assertThat(a.getAssignedAt()).isEqualTo(java.time.Instant.parse("2026-11-27T05:00:00Z"));

        a.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED);
        assertThatThrownBy(() -> service.removeFromDrs("DRS000009", out.getId())).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already delivered");
    }

    @Test
    @DisplayName("DRS list: two runs the same day with the same delivery boy are two rows; detail by number shows only that run")
    void drsSplitByNumber() {
        UUID boy = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        java.util.function.BiFunction<String, UUID, com.courier.modules.shipment.domain.DeliveryAssignment> da = (no, sid) ->
                com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(sid).deliveryBranchId(DELIVERY_BRANCH)
                        .deliveryUserId(boy).assignedAt(now).drsNumber(no).build();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(da.apply("DRS000007", s3), da.apply("DRS000007", s2), da.apply("DRS000006", s1)));
        when(deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(boy), any(), any()))
                .thenReturn(List.of(da.apply("DRS000007", s3), da.apply("DRS000007", s2), da.apply("DRS000006", s1)));

        var runs = service.listDrs(null, null, DELIVERY_BRANCH);
        assertThat(runs).extracting(ShipmentService.DrsSummary::drsNumber).containsExactly("DRS000007", "DRS000006");
        assertThat(runs).extracting(ShipmentService.DrsSummary::shipmentCount).containsExactly(2, 1);

        Shipment onRun = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        onRun.setId(s1);
        onRun.setForwarderNumber("FW-778");
        onRun.setBookingDate(java.time.LocalDate.of(2026, 12, 10));
        when(shipmentRepository.findAllByCompanyIdAndIdIn(org.mockito.ArgumentMatchers.eq(COMPANY), any())).thenReturn(List.of(onRun));
        var detail = service.getDrsDetail(boy, null, DELIVERY_BRANCH, java.time.LocalDate.now(java.time.ZoneOffset.UTC), "DRS000006");
        verify(shipmentRepository).findAllByCompanyIdAndIdIn(COMPANY, List.of(s1));
        // "With Forwarder No." runs: the co-loader's number goes with each row (printed on the DRS).
        assertThat(detail.shipments()).extracting(ShipmentService.DrsShipmentRow::forwarderNumber).containsExactly("FW-778");
        assertThat(detail.shipments()).extracting(ShipmentService.DrsShipmentRow::bookingDate).containsExactly(java.time.LocalDate.of(2026, 12, 10));
    }

    private com.courier.modules.shipment.domain.DeliveryAssignment drsRow(UUID user, UUID branch, String no) {
        return com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(UUID.randomUUID())
                .deliveryBranchId(branch).deliveryUserId(user).assignedAt(java.time.Instant.now()).drsNumber(no).build();
    }

    @Test
    @DisplayName("deliveryPersonListDrsSeesOnlyOwn: another branch arg and other people's runs are ignored")
    void deliveryPersonListDrsSeesOnlyOwn() {
        signedIn(Roles.DELIVERY_PERSON);
        UUID otherBranch = UUID.randomUUID();
        when(deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(CALLER), any(), any()))
                .thenReturn(List.of(drsRow(CALLER, DELIVERY_BRANCH, "DRS1"), drsRow(CALLER, otherBranch, "DRS3")));

        var runs = service.listDrs(null, null, otherBranch);

        assertThat(runs).extracting(ShipmentService.DrsSummary::drsNumber).containsExactlyInAnyOrder("DRS1", "DRS3");
        assertThat(runs).extracting(ShipmentService.DrsSummary::deliveryUserId).containsOnly(CALLER);
        // 1,000 delivery persons opening the app must not each load the whole company's rows.
        verify(deliveryAssignmentRepository, never()).findByCompanyAndAssignedAtBetween(any(), any(), any());
    }

    @Test
    @DisplayName("the run of a co-loader or vendor (no delivery user) is read by its branch")
    void partnerRunDetailReadsTheBranch() {
        UUID coLoader = UUID.randomUUID();
        var row = drsRow(null, DELIVERY_BRANCH, "DRS9");
        row.setCoLoaderId(coLoader);
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(row, drsRow(CALLER, DELIVERY_BRANCH, "DRS8")));

        var detail = service.getDrsDetail(null, coLoader, DELIVERY_BRANCH, java.time.LocalDate.now(java.time.ZoneOffset.UTC), null);

        assertThat(detail.drsNumber()).isEqualTo("DRS9");
    }

    @Test
    @DisplayName("deliveryPersonOtherRunDetailIs404")
    void deliveryPersonOtherRunDetailIs404() {
        signedIn(Roles.DELIVERY_PERSON);
        UUID other = UUID.randomUUID();
        when(deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(other), any(), any()))
                .thenReturn(List.of(drsRow(other, DELIVERY_BRANCH, "DRS2")));

        assertThatThrownBy(() -> service.getDrsDetail(other, null, DELIVERY_BRANCH,
                java.time.LocalDate.now(java.time.ZoneOffset.UTC), "DRS2"))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        // A null delivery user (co-loader run) is not theirs either.
        assertThatThrownBy(() -> service.getDrsDetail(null, null, DELIVERY_BRANCH,
                java.time.LocalDate.now(java.time.ZoneOffset.UTC), null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("deliveryPersonOpenReturnsIsForbidden")
    void deliveryPersonOpenReturnsIsForbidden() {
        signedIn(Roles.DELIVERY_PERSON);
        assertThatThrownBy(() -> service.openReturns()).isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
    }

    // ------------------------------------------------------------- POD rule (delivery people)

    private static final UUID RIDER = UUID.randomUUID();

    /** An OUT_FOR_DELIVERY shipment assigned to {@code deliveryUser}, ready for deliver(). */
    private com.courier.modules.shipment.domain.DeliveryAssignment outForDelivery(Shipment s, UUID deliveryUser) {
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(shipmentRepository.findByIdWithinCompanyForUpdate(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var a = com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(s.getId())
                .deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(deliveryUser)
                .assignedAt(java.time.Instant.now().minusSeconds(3600)).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));
        when(deliveryAssignmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return a;
    }

    private void riderIsDeliveryPerson(UUID user, boolean yes) {
        when(userLookup.hasRole(user, COMPANY, Roles.DELIVERY_PERSON)).thenReturn(yes);
    }

    private void latestPod(Shipment s, com.courier.modules.pod.domain.PodVerificationStatus status, boolean appCaptured) {
        latestPod(s, status, appCaptured, java.time.Instant.now());
    }

    /** As above, uploaded (row created) at {@code uploadedAt}. */
    private void latestPod(Shipment s, com.courier.modules.pod.domain.PodVerificationStatus status, boolean appCaptured,
                           java.time.Instant uploadedAt) {
        var v = com.courier.modules.pod.domain.PodVerification.builder().shipmentId(s.getId())
                .verificationStatus(status).capturedAt(appCaptured ? uploadedAt : null).build();
        v.setCreatedAt(uploadedAt);
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(v));
    }

    private void podPhotoAsset(Shipment s) {
        var asset = com.courier.modules.shipment.domain.ShipmentAsset.builder().shipmentId(s.getId())
                .assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD).kind("PHOTO").assetUrl("https://pod/p.jpg").build();
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(asset));
    }

    private static ShipmentService.DeliverCommand deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason reason, String note) {
        return new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null, null, null, null, reason, note);
    }

    private static ShipmentService.DeliverCommand deliverCmd() {
        return new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null);
    }

    @Test
    @DisplayName("deliveryPersonWithAppPodDelivers")
    void deliveryPersonWithAppPodDelivers() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true);

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    @DisplayName("deliveryPersonWithoutPodIsRefused")
    void deliveryPersonWithoutPodIsRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Upload the POD photo from the app before marking SHP2607300000001 delivered.");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("deliveryPersonPodWithoutCaptureIsRefused: a legacy (non-app) upload does not count")
    void deliveryPersonPodWithoutCaptureIsRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PASS, false);
        podPhotoAsset(s);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Upload the POD photo from the app");
    }

    @Test
    @DisplayName("failedPodDoesNotCount")
    void failedPodDoesNotCount() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.FAIL, true);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Upload the POD photo from the app");
    }

    /** Company Settings → Shipment → POD photo required: off (the default for every company). */
    private void podPhotoOptional() {
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).podPhotoRequired(false).build());
    }

    @Test
    @DisplayName("podPhotoRequired defaults to off for a new company's settings")
    void podPhotoRequiredDefaultsOff() {
        assertThat(com.courier.modules.company.domain.CompanySettings.builder().build().isPodPhotoRequired()).isFalse();
    }

    @Test
    @DisplayName("deliveryPersonDeliversWithoutPodWhenNotRequired")
    void deliveryPersonDeliversWithoutPodWhenNotRequired() {
        podPhotoOptional();
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(a.getPodOverrideReason()).isNull();
    }

    @Test
    @DisplayName("deliveryPersonWithFailedPodDeliversWhenNotRequired: the photo is optional, a failed one does not block")
    void deliveryPersonWithFailedPodDeliversWhenNotRequired() {
        podPhotoOptional();
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.FAIL, true);

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    @DisplayName("deliveryPersonStillCannotOverrideWhenNotRequired")
    void deliveryPersonStillCannotOverrideWhenNotRequired() {
        podPhotoOptional();
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);

        assertThatThrownBy(() -> service.deliver(s.getId(),
                deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.PHONE_BROKEN, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Only office staff can deliver without POD.");
    }

    @Test
    @DisplayName("deliveryPersonAtPartnerBranchStillNeedsPodWhenNotRequired")
    void deliveryPersonAtPartnerBranchStillNeedsPodWhenNotRequired() {
        podPhotoOptional();
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        when(branchService.getById(DELIVERY_BRANCH)).thenReturn(Branch.builder().branchCode("PDP-1")
                .branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER).build());

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Upload the POD photo from the app");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("officeStaffStillNeedOverrideWhenNotRequired: the setting is for delivery persons only")
    void officeStaffStillNeedOverrideWhenNotRequired() {
        podPhotoOptional();
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("give an overrideReason");
    }

    @Test
    @DisplayName("deliveryPersonCannotOverride")
    void deliveryPersonCannotOverride() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PASS, true);

        assertThatThrownBy(() -> service.deliver(s.getId(),
                deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.PHONE_BROKEN, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Only office staff can deliver without POD.");
        assertThat(a.getPodOverrideReason()).isNull();
    }

    @Test
    @DisplayName("overriding a manifested shipment back to BOOKED takes it off its manifest")
    void overrideToBookedClearsManifest() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        s.setManifestId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        org.mockito.Mockito.lenient().when(shipmentRepository.findByIdWithinCompanyForUpdate(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        org.mockito.Mockito.lenient().when(shipmentRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).manualStatusOverrideEnabled(true).build());

        service.overrideStatus(s.getId(), new ShipmentService.OverrideStatusCommand(
                ShipmentStatus.BOOKED, "wrong manifest", null, null, null, null, null, null, null, null));

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(s.getManifestId()).isNull();
    }

    @Test
    @DisplayName("a deleted draft manifest releases every linked shipment, whatever its status")
    void releaseFromDeletedManifestClearsEveryLink() {
        UUID manifest = UUID.randomUUID();
        Shipment onIt = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        onIt.setManifestId(manifest);
        Shipment overridden = existingShipment(ShipmentStatus.BOOKED);
        overridden.setId(UUID.randomUUID());
        overridden.setManifestId(manifest);
        when(shipmentRepository.findAllByCompanyIdAndManifestIdIn(COMPANY, List.of(manifest)))
                .thenReturn(List.of(onIt, overridden));
        when(shipmentRepository.findByIdWithinCompany(onIt.getId(), COMPANY)).thenReturn(Optional.of(onIt));

        service.releaseFromDeletedManifest(manifest);

        assertThat(onIt.getManifestId()).isNull();
        assertThat(onIt.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(overridden.getManifestId()).isNull();
        assertThat(overridden.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("deliveryPersonCannotForceDeliveredThroughStatusOverride")
    void deliveryPersonCannotForceDeliveredThroughStatusOverride() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).manualStatusOverrideEnabled(true).build());

        assertThatThrownBy(() -> service.overrideStatus(s.getId(), new ShipmentService.OverrideStatusCommand(
                ShipmentStatus.DELIVERED, "phone dead", null, null, null, null, "Rahul Verma", null, null, null)))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("officeDeliversDeliveryPersonShipmentWithOverride: reason, note, caller and time stored, audited")
    void officeDeliversDeliveryPersonShipmentWithOverride() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);
        java.time.Instant before = java.time.Instant.now();

        Shipment delivered = service.deliver(s.getId(),
                deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.PHONE_BROKEN, "  rider's phone fell  "));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(a.getPodOverrideReason()).isEqualTo(com.courier.modules.shipment.domain.PodOverrideReason.PHONE_BROKEN);
        assertThat(a.getPodOverrideNote()).isEqualTo("rider's phone fell");
        assertThat(a.getPodOverrideBy()).isEqualTo(CALLER);
        assertThat(a.getPodOverrideAt()).isBetween(before, java.time.Instant.now());
        verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_DELIVERED_WITHOUT_POD),
                org.mockito.ArgumentMatchers.eq("Shipment"), org.mockito.ArgumentMatchers.eq(s.getId()),
                org.mockito.ArgumentMatchers.argThat(m -> "PHONE_BROKEN".equals(m.get("reason"))
                        && RIDER.toString().equals(m.get("deliveryUserId"))));
    }

    @Test
    @DisplayName("officeWithoutOverrideIsRefused: the message names overrideReason")
    void officeWithoutOverrideIsRefused() {
        signedIn(Roles.OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.FAIL, true);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overrideReason");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("otherOverrideNeedsNote")
    void otherOverrideNeedsNote() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);

        assertThatThrownBy(() -> service.deliver(s.getId(),
                deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.OTHER, "   ")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overrideNote");

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.OTHER, "receiver signed paper"));
        assertThat(a.getPodOverrideNote()).isEqualTo("receiver signed paper");
    }

    @Test
    @DisplayName("officeWithPodNeedsNoOverride: a POD photo on file (or a non-FAIL verification) is enough")
    void officeWithPodNeedsNoOverride() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);
        podPhotoAsset(s);

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(a.getPodOverrideReason()).isNull();

        Shipment s2 = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        s2.setId(UUID.randomUUID());
        outForDelivery(s2, RIDER);
        latestPod(s2, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, false);
        assertThat(service.deliver(s2.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        verify(auditService, never()).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_DELIVERED_WITHOUT_POD),
                any(), any(), any());
    }

    @Test
    @DisplayName("operatorAssignedShipmentUnchanged: the delivery user is not a delivery person, so no POD or override is needed")
    void operatorAssignedShipmentUnchanged() {
        signedIn(Roles.OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, false);

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(a.getPodOverrideReason()).isNull();
    }

    @Test
    @DisplayName("deliveryPersonCannotDeliverOthersShipment: 404, even with an app POD on file")
    void deliveryPersonCannotDeliverOthersShipment() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PASS, true);

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);

        // No assignment at all is not theirs either.
        Shipment unassigned = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(unassigned.getId(), COMPANY)).thenReturn(Optional.of(unassigned));
        assertThatThrownBy(() -> service.deliver(unassigned.getId(), deliverCmd()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("deliveryPersonCannotMarkOthersUndelivered: 404")
    void deliveryPersonCannotMarkOthersUndelivered() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);

        assertThatThrownBy(() -> service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(s.getFailedAttempts()).isZero();
    }

    @Test
    @DisplayName("deliveryPersonCanMarkOwnUndelivered")
    void deliveryPersonCanMarkOwnUndelivered() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY))
                .thenReturn(List.of(proofAsset(s, java.time.Instant.now())));

        Shipment back = service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED, null);

        assertThat(back.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(back.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("a rider recording a failed attempt without a photo of this attempt is refused; nothing changes")
    void riderFailedAttemptNeedsPhoto() {
        signedIn(Roles.DELIVERY_OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());

        assertThatThrownBy(() -> service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("photo");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(s.getFailedAttempts()).isZero();
    }

    @Test
    @DisplayName("a proof photo from an earlier attempt does not count for a rider's failed attempt")
    void riderFailedAttemptOldPhotoDoesNotCount() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER); // dispatched an hour ago
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY))
                .thenReturn(List.of(proofAsset(s, java.time.Instant.now().minusSeconds(7200))));

        assertThatThrownBy(() -> service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.REFUSED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("photo");
    }

    @Test
    @DisplayName("a rider needs no photo for a reason not at the door (asked to deliver later, COD not ready, ...)")
    void riderFailedAttemptPhotoOnlyForDoorReasons() {
        signedIn(Roles.DELIVERY_OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());

        Shipment back = service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.RESCHEDULE_REQUESTED, null);
        assertThat(back.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("the reasons seen at the door need a photo")
    void doorReasonsNeedPhoto() {
        assertThat(java.util.Arrays.stream(com.courier.modules.shipment.domain.UndeliveredReason.values())
                .filter(com.courier.modules.shipment.domain.UndeliveredReason::needsPhoto))
                .containsExactlyInAnyOrder(
                        com.courier.modules.shipment.domain.UndeliveredReason.RECEIVER_NOT_AVAILABLE,
                        com.courier.modules.shipment.domain.UndeliveredReason.ADDRESS_INCORRECT,
                        com.courier.modules.shipment.domain.UndeliveredReason.REFUSED,
                        com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED,
                        com.courier.modules.shipment.domain.UndeliveredReason.SHIFTED);
    }

    @Test
    @DisplayName("office staff record a failed attempt without a photo")
    void officeFailedAttemptNeedsNoPhoto() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());

        Shipment back = service.markUndelivered(s.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED, null);
        assertThat(back.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("deliveryPersonCannotUploadPodForOthersShipment: 404 on the file upload and on attaching the asset")
    void deliveryPersonCannotUploadPodForOthersShipment() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);

        assertThatThrownBy(() -> service.uploadPodFile(s.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "p.jpg", "image/jpeg", "PHOTO")))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.attachPodAsset(s.getId(), "PHOTO", "https://pod/p.jpg"))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(fileStoragePort, never()).upload(any());
        verify(shipmentAssetRepository, never()).save(any());
        assertThatThrownBy(() -> service.requireOwnDelivery(s.getId()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("ownDeliveredWithin: only the caller's own delivery inside the window")
    void ownDeliveredWithinOnlyOwnRecent() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        var a = outForDelivery(s, CALLER);
        a.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED);
        a.setDeliveredAt(java.time.Instant.now().minus(java.time.Duration.ofDays(6)));
        assertThat(service.ownDeliveredWithin(s.getId(), java.time.Duration.ofDays(7))).isTrue();

        a.setDeliveredAt(java.time.Instant.now().minus(java.time.Duration.ofDays(8)));
        assertThat(service.ownDeliveredWithin(s.getId(), java.time.Duration.ofDays(7))).isFalse();

        a.setDeliveredAt(java.time.Instant.now().minus(java.time.Duration.ofDays(1)));
        a.setDeliveryUserId(RIDER);
        assertThat(service.ownDeliveredWithin(s.getId(), java.time.Duration.ofDays(7))).isFalse();

        a.setDeliveryUserId(CALLER);
        a.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.ASSIGNED);
        assertThat(service.ownDeliveredWithin(s.getId(), java.time.Duration.ofDays(7))).isFalse();
    }

    @Test
    @DisplayName("officeOverrideStillNeedsPdpPhoto: an override reason does not waive the Pickup-Delivery Partner photo rule")
    void officeOverrideStillNeedsPdpPhoto() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, true);
        when(branchService.getById(DELIVERY_BRANCH)).thenReturn(Branch.builder().branchCode("PDP-1")
                .branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER).build());

        assertThatThrownBy(() -> service.deliver(s.getId(),
                deliverCmd(com.courier.modules.shipment.domain.PodOverrideReason.PHONE_BROKEN, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("POD photo is required");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("DELIVERY_PERSON is admitted by @PreAuthorize only on deliver, markUndelivered, the POD upload pair, addProofPhoto and recordInstallation")
    void onlyRoadActionsAdmitDeliveryPerson() {
        assertThat(PreAuthorizeScan.methodsAdmitting(ShipmentServiceImpl.class, Roles.DELIVERY_PERSON))
                .containsExactlyInAnyOrder("deliver", "markUndelivered", "uploadPodFile", "attachPodAsset", "addProofPhoto", "recordInstallation",
                        "startOwnDrs");
    }

    @Test
    @DisplayName("road actions admit DELIVERY_OPERATOR, the same as DELIVERY_PERSON")
    void roadActionsAdmitDeliveryOperator() {
        assertThat(PreAuthorizeScan.methodsAdmitting(ShipmentServiceImpl.class, Roles.DELIVERY_OPERATOR))
                .contains("deliver", "markUndelivered", "uploadPodFile", "attachPodAsset", "addProofPhoto", "recordInstallation");
    }

    @Test
    @DisplayName("a Delivery Operator is held to their own shipments, like a delivery person")
    void deliveryOperatorHeldToOwnShipments() {
        signedIn(Roles.DELIVERY_OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);

        assertThatThrownBy(() -> service.requireOwnDelivery(s.getId()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("deliveryPersonCannotSendPhotoOrSignatureUrl: the app POD is the only POD, even when one is on file")
    void deliveryPersonCannotSendPhotoOrSignatureUrl() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true);

        assertThatThrownBy(() -> service.deliver(s.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/swap.jpg")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("photoUrl");
        assertThatThrownBy(() -> service.deliver(s.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, "https://pod/sig.png", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("signatureUrl");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("officeMaySendPhotoUrl: the photoUrl refusal is for delivery people only")
    void officeMaySendPhotoUrl() {
        signedIn(Roles.OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);
        riderIsDeliveryPerson(RIDER, false);

        assertThat(service.deliver(s.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/p.jpg")).getStatus())
                .isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    @DisplayName("deliveryPersonPodFromEarlierDispatchIsRefused: a POD uploaded before the current assignment does not count")
    void deliveryPersonPodFromEarlierDispatchIsRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER); // assigned an hour ago
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true, a.getAssignedAt().minusSeconds(60));

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("from an earlier delivery attempt");

        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true, a.getAssignedAt().plusSeconds(60));
        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    @DisplayName("deliveryPersonPodBeforeReDispatchIsRefused: after a failed attempt and a new Out For Delivery, the old POD is stale")
    void deliveryPersonPodBeforeReDispatchIsRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        // Added back onto the same run: assignedAt keeps the run's (earlier) time, but the shipment went
        // Out For Delivery again 10 minutes ago, after the old POD.
        java.time.Instant reDispatched = java.time.Instant.now().minusSeconds(600);
        var ofd = com.courier.modules.shipment.domain.ShipmentStatusHistory.builder().shipmentId(s.getId())
                .status(ShipmentStatus.OUT_FOR_DELIVERY).changedAt(reDispatched).build();
        when(historyRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(ofd));
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true, reDispatched.minusSeconds(300));
        assertThat(reDispatched.minusSeconds(300)).isAfter(a.getAssignedAt());

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("from an earlier delivery attempt");

        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true, reDispatched.plusSeconds(60));
        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    @DisplayName("stalePodMessage: an app POD from before the current dispatch says so, with the shipment number")
    void stalePodMessage() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true, a.getAssignedAt().minusSeconds(60));

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The POD photo on file is from an earlier delivery attempt. Take a new POD photo for SHP2607300000001.");
    }

    @Test
    @DisplayName("noPodMessageUnchanged: no usable verification at all keeps the original message")
    void noPodMessageUnchanged() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        // A FAIL or non-app verification is not "a POD on file from an earlier attempt".
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.FAIL, true, a.getAssignedAt().minusSeconds(60));

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Upload the POD photo from the app before marking SHP2607300000001 delivered.");
    }

    @Test
    @DisplayName("countOnManifest: counts a manifest's shipments in the given statuses, with no delivery-person refusal")
    void countOnManifestIgnoresDeliveryPersonGuard() {
        signedIn(Roles.DELIVERY_PERSON); // a user holding an office role as well as DELIVERY_PERSON
        UUID manifestId = UUID.randomUUID();
        Shipment dispatched = existingShipment(ShipmentStatus.DISPATCHED);
        Shipment inScan = existingShipment(ShipmentStatus.IN_SCAN);
        Shipment created = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findAllByCompanyIdAndManifestIdIn(COMPANY, List.of(manifestId)))
                .thenReturn(List.of(dispatched, inScan, created));

        assertThat(service.countOnManifest(manifestId, java.util.Set.of(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN)))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("verifyDrs: a Self DRS records who verified and printed it, once; the list and detail show it; an office DRS is refused")
    void verifyDrsRecordsVerifierOnce() {
        signedIn(Roles.COMPANY_ADMIN);
        UUID boy = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        java.util.function.BiFunction<String, Boolean, com.courier.modules.shipment.domain.DeliveryAssignment> da = (no, self) ->
                com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(UUID.randomUUID())
                        .deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(boy).assignedAt(now).drsNumber(no).selfMade(self).build();
        var a = da.apply("DRS000008", true);
        var b = da.apply("DRS000008", true);
        when(deliveryAssignmentRepository.findByDrsNumberWithinCompany(COMPANY, "DRS000008")).thenReturn(List.of(a, b));
        when(userLookup.findUser(CALLER, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.UserRef(CALLER, "Priya Desk")));

        var v = service.verifyDrs(" DRS000008 ");

        assertThat(v.verifiedBy()).isEqualTo(CALLER);
        assertThat(v.verifiedByName()).isEqualTo("Priya Desk");
        assertThat(a.getVerifiedBy()).isEqualTo(CALLER);
        assertThat(b.getVerifiedAt()).isEqualTo(v.verifiedAt());
        verify(deliveryAssignmentRepository).saveAll(List.of(a, b));

        // A reprint by someone else keeps the first verification; a parcel added later gets the same record.
        var added = da.apply("DRS000008", false);
        when(deliveryAssignmentRepository.findByDrsNumberWithinCompany(COMPANY, "DRS000008")).thenReturn(List.of(a, b, added));
        UUID other = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(other, COMPANY, "x@legacy.test", Set.of(Roles.COMPANY_ADMIN), "j2"), null,
                new AuthenticatedUser(other, COMPANY, "x@legacy.test", Set.of(Roles.COMPANY_ADMIN), "j2").authorities()));
        var again = service.verifyDrs("DRS000008");
        assertThat(again.verifiedBy()).isEqualTo(CALLER);
        assertThat(again.verifiedAt()).isEqualTo(v.verifiedAt());
        assertThat(added.getVerifiedBy()).isEqualTo(CALLER);

        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(a, b, da.apply("DRS000007", false)));
        var runs = service.listDrs(null, null, DELIVERY_BRANCH);
        assertThat(runs.get(0).verification().verifiedByName()).isEqualTo("Priya Desk");
        assertThat(runs.get(1).verification()).isNull();

        when(deliveryAssignmentRepository.findByDrsNumberWithinCompany(COMPANY, "DRS000007")).thenReturn(List.of(da.apply("DRS000007", false)));
        assertThatThrownBy(() -> service.verifyDrs("DRS000007")).isInstanceOf(BusinessRuleException.class);
        when(deliveryAssignmentRepository.findByDrsNumberWithinCompany(COMPANY, "NOPE")).thenReturn(List.of());
        assertThatThrownBy(() -> service.verifyDrs("NOPE")).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("listDrs: a run the delivery boy made himself is marked self DRS; an office run is not")
    void listDrsSelfMade() {
        UUID boy = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        java.util.function.BiFunction<String, Boolean, com.courier.modules.shipment.domain.DeliveryAssignment> da = (no, self) ->
                com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(UUID.randomUUID())
                        .deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(boy).assignedAt(now).drsNumber(no).selfMade(self).build();
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(da.apply("DRS000008", true), da.apply("DRS000008", false), da.apply("DRS000007", false)));

        var runs = service.listDrs(null, null, DELIVERY_BRANCH);

        assertThat(runs).extracting(ShipmentService.DrsSummary::drsNumber).containsExactly("DRS000008", "DRS000007");
        assertThat(runs).extracting(ShipmentService.DrsSummary::selfMade).containsExactly(true, false);

        when(deliveryAssignmentRepository.findByDeliveryUserAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(boy), any(), any()))
                .thenReturn(List.of(da.apply("DRS000008", true), da.apply("DRS000007", false)));
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        assertThat(service.getDrsDetail(boy, null, DELIVERY_BRANCH, today, "DRS000008").selfMade()).isTrue();
        assertThat(service.getDrsDetail(boy, null, DELIVERY_BRANCH, today, "DRS000007").selfMade()).isFalse();
    }

    @Test
    @DisplayName("listDrs failedCount: parcels undelivered on this run are counted as failed, not pending")
    void listDrsFailedCount() {
        UUID boy = UUID.randomUUID();
        java.time.Instant assigned = java.time.Instant.now().minusSeconds(3600);
        java.util.function.Function<UUID, com.courier.modules.shipment.domain.DeliveryAssignment> da = sid ->
                com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(sid).deliveryBranchId(DELIVERY_BRANCH)
                        .deliveryUserId(boy).assignedAt(assigned).drsNumber("DRS000042").build();
        Shipment delivered = existingShipment(ShipmentStatus.DELIVERED);
        Shipment failed = existingShipment(ShipmentStatus.IN_SCAN);
        failed.setUndeliveredAt(assigned.plusSeconds(600));
        Shipment stillOut = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment failedBeforeThisRun = existingShipment(ShipmentStatus.IN_SCAN);
        failedBeforeThisRun.setUndeliveredAt(assigned.minusSeconds(7200)); // earlier attempt, re-dispatched since
        delivered.setId(UUID.randomUUID());
        failed.setId(UUID.randomUUID());
        stillOut.setId(UUID.randomUUID());
        failedBeforeThisRun.setId(UUID.randomUUID());
        var deliveredRow = da.apply(delivered.getId());
        deliveredRow.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED);
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(deliveredRow, da.apply(failed.getId()), da.apply(stillOut.getId()),
                        da.apply(failedBeforeThisRun.getId())));
        when(shipmentRepository.findFailedDeliveries(org.mockito.ArgumentMatchers.eq(COMPANY), any()))
                .thenReturn(List.<Object[]>of(new Object[] {failed.getId(), failed.getUndeliveredAt()},
                        new Object[] {failedBeforeThisRun.getId(), failedBeforeThisRun.getUndeliveredAt()}));

        var run = service.listDrs(null, null, DELIVERY_BRANCH).get(0);

        assertThat(run.shipmentCount()).isEqualTo(4);
        assertThat(run.deliveredCount()).isEqualTo(1);
        assertThat(run.failedCount()).isEqualTo(1);
        assertThat(run.pendingCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("listDrs reads the failed parcels once for all runs, however many runs there are")
    void listDrsReadsFailedParcelsOnce() {
        java.time.Instant assigned = java.time.Instant.now().minusSeconds(3600);
        UUID boy = UUID.randomUUID();
        var rows = java.util.stream.IntStream.range(0, 300).mapToObj(i ->
                com.courier.modules.shipment.domain.DeliveryAssignment.builder().shipmentId(UUID.randomUUID())
                        .deliveryBranchId(DELIVERY_BRANCH).deliveryUserId(boy).assignedAt(assigned)
                        .drsNumber("DRS%06d".formatted(i)).build()).toList();
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(rows);
        when(shipmentRepository.findFailedDeliveries(org.mockito.ArgumentMatchers.eq(COMPANY), any()))
                .thenReturn(List.<Object[]>of(new Object[] {rows.get(7).getShipmentId(), assigned.plusSeconds(60)}));

        var runs = service.listDrs(null, null, DELIVERY_BRANCH);

        assertThat(runs).hasSize(300);
        assertThat(runs).filteredOn(r -> r.failedCount() == 1).extracting(ShipmentService.DrsSummary::drsNumber)
                .containsExactly("DRS000007");
        verify(shipmentRepository, org.mockito.Mockito.times(1)).findFailedDeliveries(any(), any());
        verify(shipmentRepository, never()).findAllByCompanyIdAndIdIn(any(), any());
    }

    @Test
    @DisplayName("deliveryPersonCannotListEligibleDestinations")
    void deliveryPersonCannotListEligibleDestinations() {
        signedIn(Roles.DELIVERY_PERSON);
        assertThatThrownBy(() -> service.findEligibleDestinationCities(DELIVERY_BRANCH))
                .isInstanceOf(com.courier.shared.exception.ForbiddenException.class);
    }

    @Test
    @DisplayName("reassignRefreshesAssignedAt: a reassignment moves the POD window forward")
    void reassignRefreshesAssignedAt() {
        var a = com.courier.modules.shipment.domain.DeliveryAssignment.builder()
                .assignedAt(java.time.Instant.now().minusSeconds(7200)).build();
        java.time.Instant before = java.time.Instant.now();
        a.reassign(CALLER, null, DELIVERY_BRANCH);
        assertThat(a.getAssignedAt()).isAfterOrEqualTo(before);
    }

    // ------------------------------------------------- delivery person: no branch/company-wide reads

    @Test
    @DisplayName("deliveryPersonCannotRunCompanyWideReads: search, summary, commission, branch performance, vendor audit, bulk track")
    void deliveryPersonCannotRunCompanyWideReads() {
        signedIn(Roles.DELIVERY_PERSON);
        ShipmentCriteria c = new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        Class<com.courier.shared.exception.ForbiddenException> forbidden = com.courier.shared.exception.ForbiddenException.class;
        assertThatThrownBy(() -> service.search(c, org.springframework.data.domain.Pageable.unpaged())).isInstanceOf(forbidden);
        assertThatThrownBy(() -> service.summaryStats(c)).isInstanceOf(forbidden);
        assertThatThrownBy(() -> service.commissionSummary(c)).isInstanceOf(forbidden);
        assertThatThrownBy(() -> service.branchPerformance(c)).isInstanceOf(forbidden);
        assertThatThrownBy(() -> service.vendorAudit(c)).isInstanceOf(forbidden);
        assertThatThrownBy(() -> service.bulkTrack(List.of("AWB1"))).isInstanceOf(forbidden);
        verify(shipmentRepository, never()).findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any());
    }

    @Test
    @DisplayName("officeCompanyWideReadsUnchanged")
    void officeCompanyWideReadsUnchanged() {
        signedIn(Roles.COMPANY_ADMIN);
        ShipmentCriteria c = new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        assertThat(service.search(c, org.springframework.data.domain.Pageable.unpaged())).isEmpty();
        assertThat(service.bulkTrack(List.of("AWB1"))).isEmpty();
    }

    @Test
    @DisplayName("createdRoleSearchReadsOwnBranchWithoutUserAdminCheck: the caller's branch comes from the user lookup port")
    void createdRoleSearchReadsOwnBranchWithoutUserAdminCheck() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(java.util.Optional.of(BOOKING_BRANCH));
        ShipmentCriteria c = new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());

        assertThat(service.search(c, org.springframework.data.domain.Pageable.unpaged())).isEmpty();

        verify(userService, never()).getById(any());
        verify(userLookup).branchOf(CALLER, COMPANY);
    }

    @Test
    @DisplayName("builtInBranchRoleSearchStillUsesUserService: built-in callers are looked up exactly as before")
    void builtInBranchRoleSearchStillUsesUserService() {
        signedIn(Roles.BRANCH_MANAGER);
        com.courier.modules.company.domain.User me = new com.courier.modules.company.domain.User();
        me.setBranchId(BOOKING_BRANCH);
        when(userService.getById(CALLER)).thenReturn(me);
        ShipmentCriteria c = new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());

        assertThat(service.search(c, org.springframework.data.domain.Pageable.unpaged())).isEmpty();

        verify(userService).getById(CALLER);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleUndeliveredAndReturnsQueuesReadOwnBranchWithoutUserAdminCheck")
    void createdRoleUndeliveredAndReturnsQueuesReadOwnBranchWithoutUserAdminCheck() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(java.util.Optional.of(BOOKING_BRANCH));
        Shipment here = new Shipment();
        here.setCurrentLocationId(BOOKING_BRANCH);
        Shipment elsewhere = new Shipment();
        elsewhere.setCurrentLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findOpenUndelivered(COMPANY)).thenReturn(List.of(here, elsewhere));
        when(shipmentRepository.findOpenReturns(COMPANY)).thenReturn(List.of(here, elsewhere));

        assertThat(service.openUndelivered()).containsExactly(here);
        assertThat(service.openReturns()).containsExactly(here);

        verify(userService, never()).getById(any());
        verify(userLookup, org.mockito.Mockito.times(2)).branchOf(CALLER, COMPANY);
    }

    @Test
    @DisplayName("builtInUndeliveredAndReturnsQueuesStillUseUserService")
    void builtInUndeliveredAndReturnsQueuesStillUseUserService() {
        signedIn(Roles.BRANCH_MANAGER);
        com.courier.modules.company.domain.User me = new com.courier.modules.company.domain.User();
        me.setBranchId(BOOKING_BRANCH);
        when(userService.getById(CALLER)).thenReturn(me);
        when(shipmentRepository.findOpenUndelivered(COMPANY)).thenReturn(List.of());
        when(shipmentRepository.findOpenReturns(COMPANY)).thenReturn(List.of());

        service.openUndelivered();
        service.openReturns();

        verify(userService, org.mockito.Mockito.times(2)).getById(CALLER);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleDrsRefusesADeliveryBoyOutsideTheirBranch: 404 before anything moves, no user admin read")
    void createdRoleDrsRefusesADeliveryBoyOutsideTheirBranch() {
        signedIn("JYOTI_ROLE");
        UUID boy = UUID.randomUUID();
        when(userLookup.contactVisibleTo(boy, CALLER, COMPANY)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.assignOutForDelivery(List.of(UUID.randomUUID()), boy, null, null, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(userService, never()).getById(any());
        verify(userLookup).contactVisibleTo(boy, CALLER, COMPANY);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("createdRoleDeliveryOtpReadsTheDeliveryBoyFromTheLookupPort")
    void createdRoleDeliveryOtpReadsTheDeliveryBoyFromTheLookupPort() {
        signedIn("JYOTI_ROLE");
        UUID boy = UUID.randomUUID();
        when(userLookup.contactVisibleTo(boy, CALLER, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(boy, "Sanju Boy", " ")));

        assertThatThrownBy(() -> service.requestDeliveryDispatchOtp(boy))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("Sanju Boy has no mobile number");
        verify(userService, never()).getById(any());
    }

    @Test
    @DisplayName("createdRoleDeliveryOtpRefusesADeliveryBoyOutsideTheirBranch: 404, no SMS")
    void createdRoleDeliveryOtpRefusesADeliveryBoyOutsideTheirBranch() {
        signedIn("JYOTI_ROLE");
        UUID boy = UUID.randomUUID();
        when(userLookup.contactVisibleTo(boy, CALLER, COMPANY)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.requestDeliveryDispatchOtp(boy))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(userService, never()).getById(any());
        verify(smsProvider, never()).send(any(), any());
        verify(deliveryDispatchOtpRepository, never()).save(any());
    }

    @Test
    @DisplayName("builtInDeliveryOtpStillReadsTheDeliveryBoyThroughUserService")
    void builtInDeliveryOtpStillReadsTheDeliveryBoyThroughUserService() {
        signedIn(Roles.BRANCH_MANAGER);
        UUID boy = UUID.randomUUID();
        com.courier.modules.company.domain.User u = new com.courier.modules.company.domain.User();
        u.setDisplayName("Sanju Boy");
        when(userService.getById(boy)).thenReturn(u);

        assertThatThrownBy(() -> service.requestDeliveryDispatchOtp(boy))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("Sanju Boy has no mobile number");
        verify(userLookup, never()).contactVisibleTo(any(), any(), any());
    }

    @Test
    @DisplayName("deliveryPersonReadsOnlyOwnShipment: by id, by number, history, charges, timeline, delivery run, items, documents, assets, e-way bill")
    void deliveryPersonReadsOnlyOwnShipment() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment mine = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(mine, CALLER);
        Shipment theirs = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        theirs.setId(UUID.randomUUID());
        theirs.setTrackingNumber("AWB-THEIRS");
        outForDelivery(theirs, RIDER);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "AWB-THEIRS")).thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "AWB-THEIRS")).thenReturn(Optional.of(theirs));
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "AWB2607300000001")).thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "AWB2607300000001")).thenReturn(Optional.of(mine));

        Class<com.courier.shared.exception.ResourceNotFoundException> notFound =
                com.courier.shared.exception.ResourceNotFoundException.class;
        UUID id = theirs.getId();
        assertThatThrownBy(() -> service.getById(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getByTrackingNumber("AWB-THEIRS")).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getHistory(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getCharges(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.timeline(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getDeliveryAssignment(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getItems(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getDocuments(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getAssets(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getEwayBill(id)).isInstanceOf(notFound);

        assertThat(service.getById(mine.getId())).isSameAs(mine);
        assertThat(service.getByTrackingNumber("AWB2607300000001")).isSameAs(mine);
        assertThat(service.getHistory(mine.getId())).isEmpty();
        assertThat(service.timeline(mine.getId())).isNotEmpty();
        assertThat(service.getDeliveryAssignment(mine.getId()).getDeliveryUserId()).isEqualTo(CALLER);
        assertThat(service.getItems(mine.getId())).isEmpty();
        assertThat(service.getDocuments(mine.getId())).isEmpty();
        assertThat(service.getAssets(mine.getId())).isEmpty();
    }

    @Test
    @DisplayName("officeReadsAnyShipmentUnchanged")
    void officeReadsAnyShipmentUnchanged() {
        signedIn(Roles.OPERATOR);
        Shipment theirs = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(theirs, RIDER);
        assertThat(service.getById(theirs.getId())).isSameAs(theirs);
        assertThat(service.getDeliveryAssignment(theirs.getId()).getDeliveryUserId()).isEqualTo(RIDER);
    }

    @Test
    @DisplayName("branchManagerListDrsUnchanged: still branch-wide, every user's runs")
    void branchManagerListDrsUnchanged() {
        signedIn(Roles.BRANCH_MANAGER);
        UUID otherBranch = UUID.randomUUID();
        when(deliveryAssignmentRepository.findByBranchAndAssignedAtBetween(org.mockito.ArgumentMatchers.eq(COMPANY), org.mockito.ArgumentMatchers.eq(DELIVERY_BRANCH), any(), any()))
                .thenReturn(List.of(drsRow(CALLER, DELIVERY_BRANCH, "DRS1"), drsRow(UUID.randomUUID(), DELIVERY_BRANCH, "DRS2")));

        assertThat(service.listDrs(null, null, DELIVERY_BRANCH))
                .extracting(ShipmentService.DrsSummary::drsNumber).containsExactlyInAnyOrder("DRS1", "DRS2");
    }

    @Test
    @DisplayName("a TO_PAY booking computes weight from the item grid, prices through the "
            + "engine, persists items/charges/history, and never touches the wallet")
    void bookingSucceeds() {
        // Zeroed explicitly: this test is about the item-grid-to-engine wiring, not the
        // minimum chargeable weight floor (covered by its own test below) — otherwise the
        // booking's 5.000kg would floor to the @BeforeEach stub's entity default (15.000).
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .defaultChargeableWeightKg(BigDecimal.ZERO).build());

        Shipment created = service.create(command());

        assertThat(created.getShipmentNumber()).isEqualTo(thisMonth() + "0001");
        assertThat(created.getTrackingNumber()).matches("\\d{11}");
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(created.getActualWeight()).isEqualByComparingTo("5.000");
        assertThat(created.getChargeableWeight()).isEqualByComparingTo("5.000");
        assertThat(created.getExpectedDeliveryDate())
                .isEqualTo(created.getBookingDate().plusDays(2));
        assertThat(created.getSenderName()).isEqualTo("Asha Shah");
        assertThat(created.getReceiverName()).isEqualTo("Rahul Verma");
        assertThat(created.getPickupPincode()).isEqualTo(PICKUP_PINCODE);
        assertThat(created.getDeliveryPincode()).isEqualTo(DELIVERY_PINCODE);
        assertThat(created.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        // Delivery Branch is resolved (see priceIt/freight calc, unchanged) purely to price
        // this booking — never persisted any more. Load Sheet assigns it for real later.
        assertThat(created.getDeliveryBranchId()).isNull();
        assertThat(created.getNextLocationId()).isNull();

        verify(itemRepository).save(any());
        verify(chargeRepository).save(any());
        verify(historyRepository).save(any());
        verify(walletService, never()).getForBranch(any());
        verify(eventPublisher, never()).publishEvent(any());
        verify(customerService).findOrCreateForBooking("Asha Shah", "9876543210");
        verify(customerService).findOrCreateForBooking("Rahul Verma", "9876500000");
        verify(crossingService, never()).createLegs(any(), any(), any());
    }

    @Test
    @DisplayName("chargeable weight is the higher of actual and volumetric: no company "
            + "minimum, even though the settings row still carries the old 15kg default")
    void chargeableWeightHasNoCompanyMinimum() {
        // @BeforeEach's stub carries the entity default (15.000kg) — it must not floor
        // anything: command()'s 5.000kg item has no dimensions, so it prices at 5.000.
        Shipment light = service.create(command());
        assertThat(light.getActualWeight()).isEqualByComparingTo("5.000");
        assertThat(light.getChargeableWeight()).isEqualByComparingTo("5.000");

        // A heavier item prices at its own weight too.
        CreateShipmentCommand heavier = new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("16.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
        Shipment heavierShipment = service.create(heavier);
        assertThat(heavierShipment.getActualWeight()).isEqualByComparingTo("16.000");
        assertThat(heavierShipment.getChargeableWeight()).isEqualByComparingTo("16.000");
    }

    @Test
    @DisplayName("volumetric weight uses the booked service type's own divisor, else 5000")
    void volumetricWeightUsesTheServiceTypesDivisor() {
        CreateShipmentCommand bulky = new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("2.000"),
                        new BigDecimal("40"), new BigDecimal("40"), new BigDecimal("40"), null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);

        // No divisor on the service: 64000 / 5000 = 12.8kg.
        Shipment byDefault = service.create(bulky);
        assertThat(byDefault.getVolumetricWeight()).isEqualByComparingTo("12.800");
        assertThat(byDefault.getChargeableWeight()).isEqualByComparingTo("13");

        // Surface at 4000: 64000 / 4000 = 16kg.
        com.courier.modules.master.domain.ServiceType surface = new com.courier.modules.master.domain.ServiceType();
        surface.setVolumetricDivisor(4000);
        when(serviceTypeRepository.findByIdWithinCompany(SERVICE_TYPE, COMPANY)).thenReturn(Optional.of(surface));
        Shipment bySurface = service.create(bulky);
        assertThat(bySurface.getVolumetricWeight()).isEqualByComparingTo("16.000");
        assertThat(bySurface.getChargeableWeight()).isEqualByComparingTo("16.000");
    }

    @Test
    @DisplayName("a crossing booking sets nextLocationId to the crossing branch (not the "
            + "delivery branch) and creates a CrossingDetail for it")
    void crossingBookingCreatesCrossingDetail() {
        Shipment created = service.create(
                command("Asha Shah", "221B Baker Street, Pune", "9876543210", true, CROSSING_BRANCH));

        assertThat(created.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        assertThat(created.getNextLocationId()).isEqualTo(CROSSING_BRANCH);

        verify(crossingService).createLegs(created.getId(), List.of(CROSSING_BRANCH), null);
    }

    @Test
    @DisplayName("crossing without a crossing branch is refused before anything is persisted")
    void crossingWithoutBranchRejected() {
        assertThatThrownBy(() -> service.create(
                command("Asha Shah", "221B Baker Street, Pune", "9876543210", true, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("crossing");

        verify(shipmentRepository, never()).save(any());
        verify(crossingService, never()).createLegs(any(), any(), any());
    }

    // ------------------------------------------------------------- District Level Freight

    @Test
    @DisplayName("booking is blocked before anything is persisted when no District Level "
            + "Freight configuration exists for this From Station + District")
    void bookingBlockedWithoutFreightConfiguration() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException(
                        "No District Level Freight configuration exists for ICHALKARANJI -> Pune."));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");

        verify(shipmentRepository, never()).save(any());
        verify(chargeRepository, never()).save(any());
        verify(itemRepository, never()).save(any());
        verify(walletService, never()).getForBranch(any());
    }

    @Test
    @DisplayName("the freight amount persisted on the charge row is District Level Freight's "
            + "own figure, not the Pricing Engine's — the Pricing Engine is still consulted "
            + "for fuel/handling/insurance/discount/round-off only")
    void persistedFreightComesFromDistrictLevelFreight() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), BigDecimal.ZERO));

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("170.0000");
        // Fuel/handling/insurance are still whatever the (unchanged) Pricing Engine call
        // returned — see the default stub in setUp().
        assertThat(captor.getValue().getFuelCharge()).isEqualByComparingTo("10.00");
        assertThat(captor.getValue().getHandlingCharge()).isEqualByComparingTo("5.00");
    }

    @Test
    @DisplayName("default rate (V276): the booking stores the freight calculation's mark; unmarked when its own rates priced it")
    void createStoresDefaultRateFlag() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO).withDefaultRate(true));
        assertThat(service.create(command()).isDefaultRate()).isTrue();

        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        assertThat(service.create(command()).isDefaultRate()).isFalse();
    }

    @Test
    @DisplayName("default rate (V276): an edit that prices the shipment again sets the mark from the new calculation")
    void editRepricingResetsDefaultRateFlag() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setDefaultRate(true);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        assertThat(updated.isDefaultRate()).isFalse();
    }

    @Test
    @DisplayName("an ODA destination's freight-calculation charge becomes the shipment's own "
            + "ODA line when the booking clerk types no manual override")
    void districtFreightOdaChargeAppliesByDefault() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getOdaCharge()).isEqualByComparingTo("250.0000");
    }

    @Test
    @DisplayName("a manual ODA override at booking still replaces District Level Freight's "
            + "own ODA figure — the 0.30.3 override behaviour is unchanged")
    void manualOdaOverrideStillWinsOverDistrictFreight() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));

        service.create(commandWithOdaOverride(new BigDecimal("300.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getOdaCharge()).isEqualByComparingTo("300.0000");
    }

    @Test
    @DisplayName("a Rate/KG override below the calculated rate is refused before anything "
            + "is persisted")
    void ratePerKgOverrideBelowCalculatedRateRejected() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        assertThatThrownBy(() -> service.create(commandWithRatePerKgOverride(new BigDecimal("15.00"))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot be lowered");

        verify(shipmentRepository, never()).save(any());
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("a Rate/KG override above the calculated rate raises freight and its GST "
            + "on the difference only — same delta-algebra the ODA override already uses")
    void ratePerKgOverrideAboveCalculatedRateRaisesFreightAndGst() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // ratePerKgOverride 25.00 x chargeableWeight 5.000 = 125.00, vs. the Pricing
        // Engine's own (now-superseded) freight of 100.00 — a 25.00 delta, GST'd at the
        // booking branch's own 18% on the difference only: 20.70 (priced) + 4.50 = 25.20.
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("125.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("25.20");
    }

    @Test
    @DisplayName("GST on charges added at booking follows Settings → Finance → GST Percentage, not the branch's 18%")
    void bookingGstFollowsCompanySettings() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).gstPercentage(BigDecimal.ZERO).build());

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        // The 25.00 freight rise carries no GST at 0%: only the engine's own (stubbed) 20.70 remains.
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("125.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("20.70");
    }

    @Test
    @DisplayName("a business customer's booking is priced at the customer's GST %, also on the charges added on top")
    void bookingGstFollowsTheBusinessCustomer() {
        UUID customer = UUID.randomUUID();
        var customerGst = mock(com.courier.modules.customerbilling.application.CustomerGst.class);
        when(customerGst.percent(customer)).thenReturn(new BigDecimal("12.00"));
        service.setCustomerGst(customerGst);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("125.00"), BigDecimal.ZERO));
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).gstPercentage(BigDecimal.ZERO).build());
        // The engine answers with the rate it was asked for: 100.00 freight + 12.00 GST.
        when(pricingEngine.calculate(any())).thenAnswer(call -> {
            BigDecimal gst = call.<com.courier.modules.pricing.application.command.PricingCommand>getArgument(0).gstPercentage();
            BigDecimal z = BigDecimal.ZERO;
            return new PricingResult(null, null, z, z, z, new BigDecimal("100.00"), z, z, z, z, z, List.of(), gst, z, z,
                    new BigDecimal("100.00").add(gst), null, gst);
        });

        service.create(withCod(command(), "0", customer));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("125.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("15.00"); // 12% of 125, company rate 0
    }

    private com.courier.modules.shipment.domain.ShipmentCharge bookAndCaptureCharge() {
        service.create(command());
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        return captor.getValue();
    }

    private void configureToPayCharge(String amount) {
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .toPayCharge(new BigDecimal(amount)).build());
    }

    @Test
    @DisplayName("a To-Pay booking gets the company's To-Pay charge added by the backend, "
            + "taxed with GST at the booking branch's rate")
    void toPayBookingAddsConfiguredChargeWithGst() {
        configureToPayCharge("50.00");

        var charge = bookAndCaptureCharge();

        assertThat(charge.getToPayCharge()).isEqualByComparingTo("50.00");
        // 20.70 (priced) + 18% of 50.00 = 9.00
        assertThat(charge.getGstAmount()).isEqualByComparingTo("29.70");
    }

    @Test
    @DisplayName("the To-Pay charge raises the stored net amount by charge + GST")
    void toPayChargeRaisesNetAmount() {
        var without = bookAndCaptureCharge();
        org.mockito.Mockito.clearInvocations(chargeRepository);
        configureToPayCharge("50.00");

        var with = bookAndCaptureCharge();

        // 59.00 before the company's round-off rule re-rounds the total
        assertThat(with.getNetAmount().subtract(without.getNetAmount()).doubleValue())
                .isBetween(55.0, 65.0);
    }

    @Test
    @DisplayName("a PAID booking never carries the To-Pay charge, whatever the setting says")
    void paidBookingHasNoToPayCharge() {
        configureToPayCharge("50.00");
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        assertThat(bookAndCaptureCharge().getToPayCharge()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a COD booking never carries the To-Pay charge — it collects at delivery "
            + "but is the consignee's money, not To-Pay freight")
    void codBookingHasNoToPayCharge() {
        configureToPayCharge("50.00");
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);
        allowWallet();

        service.create(withCod(command(), "1000", null));
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getToPayCharge()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("COD: 2% of the collection amount, at least 100, taxed; counter COD freight is paid at booking")
    void counterCodChargesTwoPercentAndIsPaidAtBooking() {
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);
        allowWallet();

        Shipment created = service.create(withCod(command(), "10000", null));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(created.getCodAmount()).isEqualByComparingTo("10000");
        assertThat(captor.getValue().getCodCharge()).isEqualByComparingTo("200");   // 2% of 10,000
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("56.70"); // 20.70 + 18% of 200
        verify(walletService).getForBranch(BOOKING_BRANCH);
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    @Test
    @DisplayName("credit-client COD is billed: no wallet debit at the counter")
    void creditCodIsBilledNotPaidAtTheCounter() {
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);

        service.create(withCod(command(), "3000", UUID.randomUUID()));

        verify(walletService, never()).getForBranch(any());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    private static PaymentMode creditMode() {
        PaymentMode tbb = paymentMode(false);
        tbb.setCollectAtDelivery(false);
        tbb.setRequiresCreditAccount(true);
        return tbb;
    }

    @Test
    @DisplayName("a credit booking keeps the amount to collect, stays billed, and touches no wallet at booking")
    void creditBookingCarriesACollectionAmount() {
        PaymentMode tbb = creditMode();
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbb);

        Shipment created = service.create(withCod(command(), "3000", UUID.randomUUID()));

        assertThat(created.getPaymentModeId()).isEqualTo(PAYMENT_MODE);
        assertThat(created.getCodAmount()).isEqualByComparingTo("3000");
        verify(walletService, never()).getForBranch(any());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    @Test
    @DisplayName("a collection amount above the limit is refused by booking and by its preview, before anything is saved")
    void refusesAnUnreasonableCollectionAmount() {
        PaymentMode tbb = creditMode();
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbb);
        CreateShipmentCommand slip = withCod(command(), "702880455", UUID.randomUUID());

        assertThatThrownBy(() -> service.create(slip))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("amount to collect");
        assertThatThrownBy(() -> service.preview(slip))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("amount to collect");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("an edit refuses a new collection amount above the limit, but leaves a saved one alone")
    void editChecksOnlyAChangedCollectionAmount() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, false);
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);

        assertThatThrownBy(() -> service.update(s.getId(), withForm(collecting("300000"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("amount to collect");

        s.setCodAmount(new BigDecimal("300000"));
        service.update(s.getId(), withForm(collecting("300000.00")));
        assertThat(s.getCodAmount()).isEqualByComparingTo("300000");
        service.update(s.getId(), withForm(collecting("3000")));
        assertThat(s.getCodAmount()).isEqualByComparingTo("3000");
    }

    private static com.courier.modules.shipment.application.command.ShipmentEditForm collecting(String amount) {
        return new com.courier.modules.shipment.application.command.ShipmentEditForm(null, null, null, new BigDecimal(amount), null,
                false, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("a paid booking ignores an amount to collect")
    void paidBookingCarriesNoCollectionAmount() {
        PaymentMode paid = paymentMode(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paid);
        allowWallet();

        assertThat(service.create(withCod(command(), "3000", null)).getCodAmount()).isNull();
    }

    @Test
    @DisplayName("a COD booking without a collection amount is refused")
    void codNeedsACollectionAmount() {
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("COD collection amount");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("Charges Master: ticked charges add to Other Charges with GST and are kept per line; COD only when ticked")
    void tickedChargesFromTheChargesMaster() {
        com.courier.modules.charge.domain.BookingChargeRate awb = com.courier.modules.charge.domain.BookingChargeRate.of(null,
                com.courier.modules.charge.domain.BookingChargeCode.AWB);
        awb.set(com.courier.modules.charge.domain.BookingChargeCalc.FIXED, new BigDecimal("50"), null, true);
        when(bookingChargeRates.findCompanyRates(any())).thenReturn(List.of(awb));
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);
        allowWallet();

        var picks = List.of(new com.courier.modules.charge.application.BookingChargeService.Picked(
                com.courier.modules.charge.domain.BookingChargeCode.AWB, new BigDecimal("40")));
        service.create(withPicks(withCod(command(), "10000", null), picks));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getCodCharge()).isEqualByComparingTo("0");     // COD left unticked
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("40"); // the typed AWB amount
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("27.90"); // 20.70 + 18% of 40
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> line =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);
        verify(bookingChargeLines).save(line.capture());
        assertThat(line.getValue().getCode()).isEqualTo(com.courier.modules.charge.domain.BookingChargeCode.AWB);
        assertThat(line.getValue().getAmount()).isEqualByComparingTo("40");
    }

    @Test
    @DisplayName("V195: a customer's fuel % of the total rides as Other Charges with GST and is kept as a FUEL line")
    void customerFuelOnTotal() {
        UUID customerId = UUID.randomUUID();
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setFuelPercent(new BigDecimal("10"));
        row.setFuelOn("TOTAL");
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(row));
        allowWallet();

        service.create(withCustomer(command(), customerId));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> line =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);
        verify(bookingChargeLines).save(line.capture());
        assertThat(line.getValue().getCode()).isEqualTo(com.courier.modules.charge.domain.BookingChargeCode.FUEL);
        assertThat(line.getValue().getAmount()).isPositive();
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo(line.getValue().getAmount());
    }

    @Test
    @DisplayName("V306: a booking takes the customer's fuel % of its own package type, not another's")
    void customerFuelPerPackageType() {
        UUID customerId = UUID.randomUUID();
        var all = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        all.setFuelPercent(new BigDecimal("10"));
        var other = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, UUID.randomUUID());
        other.setFuelPercent(new BigDecimal("50"));
        var own = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, command().packageTypeId());
        own.setFuelPercent(new BigDecimal("20"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(all, other));
        allowWallet();
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> line =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);

        service.create(withCustomer(command(), customerId));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(all, other, own));
        service.create(withCustomer(command(), customerId));

        verify(bookingChargeLines, org.mockito.Mockito.times(2)).save(line.capture());
        assertThat(line.getAllValues().get(0).getAmount()).isPositive();
        assertThat(line.getAllValues().get(1).getAmount())
                .isEqualByComparingTo(line.getAllValues().get(0).getAmount().multiply(new BigDecimal("2")));
    }

    @Test
    @DisplayName("V305: a business customer's minimum weight for the service is charged and stored; not on a document, nor without the customer")
    void customerMinimumWeightAtBooking() {
        UUID customerId = UUID.randomUUID();
        var all = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        all.setMinChargeableWeight(new BigDecimal("50"));
        var own = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, command().serviceTypeId(), null);
        own.setMinChargeableWeight(new BigDecimal("80"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(all, own));
        allowWallet();

        Shipment booked = service.create(withCustomer(command(), customerId));
        assertThat(booked.getActualWeight()).isLessThan(new BigDecimal("80"));
        assertThat(booked.getChargeableWeight()).isEqualByComparingTo("80");
        assertThat(booked.getMinWeightApplied()).isEqualByComparingTo("80");
        // The freight is worked out on it too.
        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(kg -> kg != null && kg.compareTo(new BigDecimal("80")) == 0), any(), any(), any());

        Shipment cash = service.create(command());
        assertThat(cash.getChargeableWeight()).isLessThan(new BigDecimal("80"));
        assertThat(cash.getMinWeightApplied()).isNull();

        PackageType document = packageType(null);
        document.setDocumentType(true);
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(document);
        Shipment papers = service.create(withCustomer(command(), customerId));
        assertThat(papers.getChargeableWeight()).isLessThan(new BigDecimal("80"));
        assertThat(papers.getMinWeightApplied()).isNull();
    }

    @Test
    @DisplayName("Business customer: their own charges and FOV rule are added without ticking, on TBB and on Paid; not without a customer")
    void customerBookingAddsCustomerChargesAndFov() {
        UUID customerId = UUID.randomUUID();
        com.courier.modules.charge.domain.BookingChargeRate pickup = com.courier.modules.charge.domain.BookingChargeRate.of(
                customerId, com.courier.modules.charge.domain.BookingChargeCode.PICKUP);
        pickup.set(com.courier.modules.charge.domain.BookingChargeCalc.FIXED, new BigDecimal("300"), null, true);
        com.courier.modules.charge.domain.BookingChargeRate reverse = com.courier.modules.charge.domain.BookingChargeRate.of(
                customerId, com.courier.modules.charge.domain.BookingChargeCode.REVERSE_PICKUP);
        reverse.set(com.courier.modules.charge.domain.BookingChargeCalc.FIXED, new BigDecimal("70"), null, true);
        com.courier.modules.charge.domain.BookingChargeRate packing = com.courier.modules.charge.domain.BookingChargeRate.of(
                customerId, com.courier.modules.charge.domain.BookingChargeCode.REVERSE_PACKING);
        packing.set(com.courier.modules.charge.domain.BookingChargeCalc.FIXED, new BigDecimal("30"), null, true);
        when(bookingChargeRates.findCustomerRates(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(pickup, reverse, packing));
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setFovPercent(new BigDecimal("0.2"));
        row.setFovMin(new BigDecimal("150"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(row));
        PaymentMode tbb = new PaymentMode();
        tbb.setCode("TBB");
        tbb.setRequiresCreditAccount(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbb);
        allowWallet();

        service.create(withCustomer(command(), customerId));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("300");
        assertThat(captor.getValue().getInsuranceCharge()).isEqualByComparingTo("150");
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> line =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);
        verify(bookingChargeLines).save(line.capture());
        assertThat(line.getValue().getCode()).isEqualTo(com.courier.modules.charge.domain.BookingChargeCode.PICKUP);

        // A Paid booking for the same customer: the same charges (was TBB / COD only).
        org.mockito.Mockito.clearInvocations(chargeRepository);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(false));
        service.create(withCustomer(command(), customerId));
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("300");
        assertThat(captor.getValue().getInsuranceCharge()).isEqualByComparingTo("150");

        // A Reverse Shipment for them: the reverse pick up and packing charges too.
        org.mockito.Mockito.clearInvocations(chargeRepository);
        service.create(withCustomer(command(), customerId, true));
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("400");

        // No business customer: nothing added.
        org.mockito.Mockito.clearInvocations(chargeRepository);
        service.create(command());
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Cash / Credit Booking: a typed FOV and fuel surcharge replace the system's; typed with no fuel % still applies")
    void typedFovAndFuelReplaceTheSystems() {
        UUID customerId = UUID.randomUUID();
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setFuelPercent(new BigDecimal("10"));
        row.setFovPercent(new BigDecimal("0.2"));
        row.setFovMin(new BigDecimal("150"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(row));
        allowWallet();

        service.create(withTyped(withCustomer(command(), customerId), new BigDecimal("75"), new BigDecimal("42")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getInsuranceCharge()).isEqualByComparingTo("75");
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("42");
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> line =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);
        verify(bookingChargeLines).save(line.capture());
        assertThat(line.getValue().getCode()).isEqualTo(com.courier.modules.charge.domain.BookingChargeCode.FUEL);
        assertThat(line.getValue().getAmount()).isEqualByComparingTo("42");

        // A walk-in (no customer, no fuel %, FOV not ticked): typed amounts are charged all the same.
        org.mockito.Mockito.clearInvocations(chargeRepository);
        service.create(withTyped(command(), new BigDecimal("120"), new BigDecimal("30")));
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getInsuranceCharge()).isEqualByComparingTo("120");
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("30");

        // Fuel typed as 0 for a customer with a fuel %: no fuel.
        org.mockito.Mockito.clearInvocations(chargeRepository);
        service.create(withTyped(withCustomer(command(), customerId), null, BigDecimal.ZERO));
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getOtherCharges()).isEqualByComparingTo("0");
        assertThat(captor.getValue().getInsuranceCharge()).isEqualByComparingTo("150");
    }

    private com.courier.modules.shipment.domain.ShipmentCharge lastSavedCharge() {
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        return captor.getValue();
    }

    private void documentPackage() {
        PackageType document = packageType(null);
        document.setDocumentType(true);
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(document);
    }

    @Test
    @DisplayName("a document is booked without FOV and ODA: not from the customer's rule, the rate card, a tick or a typed amount")
    void documentWithoutFovAndOda() {
        UUID customerId = UUID.randomUUID();
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setFovPercent(new BigDecimal("0.2"));
        row.setFovMin(new BigDecimal("150"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(row));
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));
        allowWallet();
        documentPackage();

        Shipment booked = service.create(withCustomer(command(), customerId));
        assertThat(booked.isInsuranceApplicable()).isFalse();
        assertThat(lastSavedCharge().getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(lastSavedCharge().getOdaCharge()).isEqualByComparingTo("0");

        service.create(withTyped(commandWithOdaOverride(new BigDecimal("300.00")), new BigDecimal("75"), null));
        assertThat(lastSavedCharge().getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(lastSavedCharge().getOdaCharge()).isEqualByComparingTo("0");

        // The preview the booking screens show says the same.
        var preview = service.preview(withTyped(commandWithOdaOverride(new BigDecimal("300.00")), new BigDecimal("75"), null)).charges().charge();
        assertThat(preview.getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(preview.getOdaCharge()).isEqualByComparingTo("0");

        // A parcel is charged both, as before.
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType(null));
        service.create(withCustomer(command(), customerId));
        assertThat(lastSavedCharge().getInsuranceCharge()).isEqualByComparingTo("150");
        assertThat(lastSavedCharge().getOdaCharge()).isEqualByComparingTo("250");
    }

    @Test
    @DisplayName("editing a document re-prices it without FOV and ODA, also when the screen sends the booked ones back")
    void editedDocumentWithoutFovAndOda() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        documentPackage();

        Shipment saved = service.update(existing.getId(), withFovAndOda(updateCommand(0L), new BigDecimal("250")));

        assertThat(saved.isInsuranceApplicable()).isFalse();
        assertThat(lastSavedCharge().getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(lastSavedCharge().getOdaCharge()).isEqualByComparingTo("0");
    }

    private static UpdateShipmentCommand withFovAndOda(UpdateShipmentCommand c, BigDecimal oda) {
        try {
            var parts = UpdateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = switch (parts[i].getName()) {
                    case "insuranceApplicable" -> Boolean.TRUE;
                    case "odaCharge" -> oda;
                    default -> parts[i].getAccessor().invoke(c);
                };
                types[i] = parts[i].getType();
            }
            return UpdateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("Recalculate charges: a document's FOV and ODA are taken off")
    void recalculateDocumentWithoutFovAndOda() {
        documentPackage();
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("900.00"))
                .insuranceCharge(new BigDecimal("150")).odaCharge(new BigDecimal("250")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setInsuranceApplicable(true);

        service.recalculateCreditCharges(s.getId(), true, "Documents");

        assertThat(s.isInsuranceApplicable()).isFalse();
        assertThat(lastSavedCharge().getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(lastSavedCharge().getOdaCharge()).isEqualByComparingTo("0");
    }

    private static CreateShipmentCommand withTyped(CreateShipmentCommand c, BigDecimal fov, BigDecimal fuel) {
        try {
            var parts = CreateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = parts[i].getAccessor().invoke(c);
                types[i] = parts[i].getType();
                if (parts[i].getName().equals("fovCharge")) values[i] = fov;
                if (parts[i].getName().equals("fuelCharge")) values[i] = fuel;
            }
            return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CreateShipmentCommand withCustomer(CreateShipmentCommand c, UUID customerId) {
        return withCustomer(c, customerId, false);
    }

    private static CreateShipmentCommand withCustomer(CreateShipmentCommand c, UUID customerId, boolean returnPickup) {
        try {
            var parts = CreateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = parts[i].getAccessor().invoke(c);
                types[i] = parts[i].getType();
                if (parts[i].getName().equals("businessCustomerId")) values[i] = customerId;
                if (parts[i].getName().equals("returnPickup")) values[i] = returnPickup;
            }
            return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("Charges Master: an inactive charge outside the 8 booking charges cannot be ticked")
    void inactiveChargeIsRefused() {
        var picks = List.of(new com.courier.modules.charge.application.BookingChargeService.Picked(
                com.courier.modules.charge.domain.BookingChargeCode.INSURANCE, java.math.BigDecimal.TEN));
        assertThatThrownBy(() -> service.create(withPicks(command(), picks)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not active");
        verify(shipmentRepository, never()).save(any());
    }

    private static CreateShipmentCommand withPicks(CreateShipmentCommand c,
                                                   List<com.courier.modules.charge.application.BookingChargeService.Picked> picks) {
        try {
            var parts = CreateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = parts[i].getAccessor().invoke(c);
                types[i] = parts[i].getType();
                if (parts[i].getName().equals("additionalCharges")) values[i] = picks;
            }
            return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void codChargeIsTwoPercentWithAHundredMinimum() {
        assertThat(ShipmentServiceImpl.codCharge(new BigDecimal("1000"))).isEqualByComparingTo("100");
        assertThat(ShipmentServiceImpl.codCharge(new BigDecimal("12500"))).isEqualByComparingTo("250");
        assertThat(ShipmentServiceImpl.codCharge(null)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("In Scan: only parcels still on the way are reported missing; one already received is left out")
    void shortageTicketLeavesOutReceivedParcels() {
        Shipment received = existingShipment(ShipmentStatus.IN_SCAN);
        Shipment onTheWay = existingShipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "AWB-IN")).thenReturn(Optional.of(received));
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "AWB-WAY")).thenReturn(Optional.of(onTheWay));
        var category = mock(com.courier.modules.support.domain.TicketCategory.class);
        when(category.isActive()).thenReturn(true);
        when(category.getName()).thenReturn("Shipment Issue");
        when(ticketCategoryService.listCategories()).thenReturn(List.of(category));
        var ticket = mock(com.courier.modules.support.domain.Ticket.class);
        when(ticket.getTicketNumber()).thenReturn("TKT-1");
        when(ticketService.create(any())).thenReturn(ticket);

        var none = service.inScan(DELIVERY_BRANCH, List.of(), "MFT-1", List.of("AWB-IN"), null, null);
        assertThat(none.shortageTicketNumber()).isNull();
        verify(ticketService, never()).create(any());

        var one = service.inScan(DELIVERY_BRANCH, List.of(), "MFT-1", List.of("AWB-IN", "AWB-WAY", "AWB-UNKNOWN"), null, null);
        assertThat(one.shortageTicketNumber()).isEqualTo("TKT-1");
        var raised = org.mockito.ArgumentCaptor.forClass(com.courier.modules.support.application.command.CreateTicketCommand.class);
        verify(ticketService).create(raised.capture());
        assertThat(raised.getValue().subject()).contains("2 shipment(s)");
        assertThat(raised.getValue().description()).contains("AWB-WAY").contains("AWB-UNKNOWN").doesNotContain("AWB-IN");
    }

    @Test
    @DisplayName("preview gives the charges booking then stores, and saves nothing")
    void previewMatchesTheBooking() {
        configureToPayCharge("50.00");
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));

        var preview = service.preview(command());

        verify(shipmentRepository, never()).save(any());
        verify(chargeRepository, never()).save(any());
        verify(itemRepository, never()).save(any());
        verify(customerService, never()).findOrCreateForBooking(any(), any());
        verify(monthlyShipmentNumberRepository, never()).next(any());
        verify(companyShipmentSequenceRepository, never()).nextValue();
        verify(eventPublisher, never()).publishEvent(any());
        verify(walletService, never()).getForBranch(any());
        assertThat(preview.walletSufficient()).isNull();
        assertThat(preview.chargeableWeight()).isEqualByComparingTo("5.000");

        var booked = bookAndCaptureCharge();
        assertThat(preview.charges().charge()).usingRecursiveComparison()
                .ignoringFields("id", "companyId", "shipmentId").isEqualTo(booked);
        assertThat(booked.getToPayCharge()).isEqualByComparingTo("50.00");
    }

    @Test
    @DisplayName("preview of a Paid booking reports a short wallet and a needed E-Way Bill instead of refusing")
    void previewReportsShortWalletAndEwayBill() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("10.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);
        when(ewayBillService.isRequired(any())).thenReturn(true);

        var preview = service.preview(command());

        assertThat(preview.walletSufficient()).isFalse();
        assertThat(preview.walletAvailable()).isEqualByComparingTo("10.00");
        assertThat(preview.ewayBillRequired()).isTrue();
        verify(ewayBillService, never()).requireBookingData(any(), any());

        when(wallet.getAvailableBalance()).thenReturn(preview.charges().charge().getNetAmount());
        assertThat(service.preview(command()).walletSufficient()).isTrue();
    }

    @Test
    @DisplayName("preview refuses what booking would refuse: COD without the amount to collect")
    void previewRefusesWhatBookingRefuses() {
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);

        assertThatThrownBy(() -> service.preview(command()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("COD collection amount");
    }

    private void allowWallet() {
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("100000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);
    }

    /** {@code c} with a COD collection amount and, optionally, a credit client. */
    private static CreateShipmentCommand withCod(CreateShipmentCommand c, String amount, UUID businessCustomerId) {
        try {
            var parts = CreateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = parts[i].getAccessor().invoke(c);
                types[i] = parts[i].getType();
                if (parts[i].getName().equals("codAmount")) values[i] = new BigDecimal(amount);
                if (parts[i].getName().equals("businessCustomerId")) values[i] = businessCustomerId;
            }
            return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("a company that sets the To-Pay charge to zero charges nothing on To-Pay bookings")
    void zeroConfiguredToPayChargeChargesNothing() {
        configureToPayCharge("0");

        var charge = bookAndCaptureCharge();

        assertThat(charge.getToPayCharge()).isEqualByComparingTo("0");
        assertThat(charge.getGstAmount()).isEqualByComparingTo("20.70");
    }

    @Test
    @DisplayName("a weight outside every configured slab is refused before anything is "
            + "persisted, exactly like a missing configuration")
    void unsupportedWeightBlocksBooking() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException(
                        "Weight 2001 KG is outside the configured 1-2000 KG range for ICHALKARANJI -> Pune."));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside the configured");

        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("a PREPAID booking checks the wallet balance before committing and "
            + "publishes the AFTER_COMMIT debit event")
    void prepaidBookingChecksBalanceAndPublishesEvent() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        Shipment created = service.create(command());

        verify(walletService).getForBranch(BOOKING_BRANCH);
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("a Paid booking taken by Razorpay skips the wallet, records the payment pending and publishes no debit")
    void razorpayBookingSkipsWallet() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));

        Shipment created = service.create(command(), new com.courier.modules.shipment.application.command.CounterPayment(
                com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY, null));

        verify(shipmentPaymentService).requireRazorpayReady(COMPANY);
        verify(walletService, never()).getForBranch(any());
        verify(shipmentPaymentService).recordAtBooking(any(Shipment.class),
                org.mockito.ArgumentMatchers.eq(com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY),
                org.mockito.ArgumentMatchers.isNull(), any(BigDecimal.class), org.mockito.ArgumentMatchers.isNull());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("a Paid booking taken by UPI QR debits the wallet as before and records the payment with its reference")
    void upiQrBookingDebitsWallet() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        service.create(command(), new com.courier.modules.shipment.application.command.CounterPayment(
                com.courier.modules.shipment.domain.ShipmentPayment.Method.UPI_QR, "412345678901"));

        verify(shipmentPaymentService).recordAtBooking(any(Shipment.class),
                org.mockito.ArgumentMatchers.eq(com.courier.modules.shipment.domain.ShipmentPayment.Method.UPI_QR),
                org.mockito.ArgumentMatchers.eq("412345678901"), any(BigDecimal.class), org.mockito.ArgumentMatchers.isNull());
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    @Test
    @DisplayName("QR/UPI into a company admin's account (V235): no wallet check or debit; the admin is recorded with the payment")
    void upiToAdminSkipsWallet() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        UUID admin = UUID.randomUUID();

        Shipment created = service.create(command(), new com.courier.modules.shipment.application.command.CounterPayment(
                com.courier.modules.shipment.domain.ShipmentPayment.Method.UPI_QR, "412345678901", admin));

        verify(shipmentPaymentService).requireUpiReceiver(admin);
        verify(walletService, never()).getForBranch(any());
        verify(shipmentPaymentService).recordAtBooking(any(Shipment.class),
                org.mockito.ArgumentMatchers.eq(com.courier.modules.shipment.domain.ShipmentPayment.Method.UPI_QR),
                org.mockito.ArgumentMatchers.eq("412345678901"), any(BigDecimal.class), org.mockito.ArgumentMatchers.eq(admin));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("a Razorpay choice on a To Pay booking is refused")
    void razorpayOnlyForPaid() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(false));

        assertThatThrownBy(() -> service.create(command(), new com.courier.modules.shipment.application.command.CounterPayment(
                com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("only on a Paid booking");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("an insufficient wallet balance refuses the booking before anything is persisted")
    void insufficientBalanceRefused() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("10.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient wallet balance");

        verify(shipmentRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("the commission breakdown is computed from the booking branch's own "
            + "percentages and stored on the charge row — branch commission is taken on "
            + "freight AFTER the company's service charge is deducted, not the original freight")
    void commissionComputedFromBookingBranchPercentages() {
        // freight 100.00, otherCharges 0; PUNE's default percentages (V25): commission on
        // basic freight 10%, company service charge 10%, commission on other charges 20%
        // (so the branch keeps 80% of other charges — none here).
        // companyCommissionOnBasicFreight = 100 * 10% = 10
        // remainingFreight               = 100 - 10 = 90
        // commissionOnBasicFreight       = 90 * 10% = 9
        Shipment created = service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("9.0000");
        assertThat(captor.getValue().getBranchCommissionOnOtherAmount()).isEqualByComparingTo("0.0000");
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        // totalCommission is every line summed (9 + 0 + 10) — not just the branch's own
        // two, which is the (smaller) amount that actually gets credited to its wallet.
        assertThat(captor.getValue().getTotalCommission()).isEqualByComparingTo("19.0000");
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("branch commission on freight after company service charge deduction — "
            + "worked example: freight 100, service charge 10%, branch commission 20% -> "
            + "company cut 10, remaining 90, branch commission 18")
    void commissionOnRemainingFreightWorkedExample() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("18.0000");
    }

    @Test
    @DisplayName("0% company service charge — branch commission is taken on the full, "
            + "un-deducted freight")
    void commissionWithZeroServiceCharge() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(BigDecimal.ZERO)
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("0.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("20.0000");
    }

    @Test
    @DisplayName("0% branch commission — company still takes its service charge, branch gets "
            + "nothing off freight")
    void commissionWithZeroBranchCommission() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(BigDecimal.ZERO)
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("a different freight amount (500) still deducts the company's share first")
    void commissionWithDifferentFreightAmount() {
        // Freight is District Level Freight's own figure now, not the Pricing Engine's —
        // varying it here means restubbing freightCalculationService, not pricingResult.
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("500.00"), BigDecimal.ZERO));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // companyCommissionOnBasicFreight = 500 * 10% = 50; remaining = 450; branch = 450 * 20% = 90
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("50.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("90.0000");
    }

    @Test
    @DisplayName("a decimal freight amount rounds the same way through both cuts")
    void commissionWithDecimalFreightAmount() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("133.33"), BigDecimal.ZERO));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("15.00"))
                .companyServiceChargePercentage(new BigDecimal("7.50"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // companyCommissionOnBasicFreight = 133.33 * 7.5% = 9.99975 -> 9.9998 (HALF_UP, 4dp)
        // remaining = 133.33 - 9.9998 = 123.3302; branch = 123.3302 * 15% = 18.49953 -> 18.4995
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("9.9998");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("18.4995");
    }

    @Test
    @DisplayName("a PREPAID booking's commission is not published at booking time any more — "
            + "only the debit event is")
    void prepaidBookingNoLongerPublishesCommissionAtBooking() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);
        when(branchService.getById(any())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());

        service.create(command());

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    // Commission-on-dispatch tests moved to ShipmentMovementServiceImplTest's scanOneIn
    // section — commission now credits on in-scan at the final delivery branch, not on
    // Trip Challan (manifest dispatch) creation. See ShipmentEvent.InScanCommissionEarned.

    @Test
    @DisplayName("dispatching a manifest no longer publishes any commission event — "
            + "commission credits later, on in-scan at the final delivery branch")
    void dispatchNeverPublishesCommission() {
        Shipment shipment = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        when(branchService.getById(BOOKING_BRANCH)).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());

        service.transitionToDispatched(List.of(shipment.getId()), UUID.randomUUID(), UUID.randomUUID(),
                BOOKING_BRANCH);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(chargeRepository, never()).findByShipmentIdIn(any());
    }

    @Test
    @DisplayName("first outscan sets the expected delivery to outscan date + delivery time, looked up before the shipment changes")
    void firstOutscanCountsExpectedDeliveryFromToday() {
        Shipment shipment = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setBookingDate(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusDays(10));
        shipment.setExpectedDeliveryDate(shipment.getBookingDate().plusDays(2));
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));
        var coverage = org.mockito.Mockito.mock(com.courier.modules.districtfreight.domain.NetworkCoveragePort.class);
        List<ShipmentStatus> statusAtLookup = new ArrayList<>();
        when(coverage.coverage(any(), any(), any())).thenAnswer(inv -> {
            statusAtLookup.add(shipment.getStatus());
            return Optional.empty();
        });
        service.setNetworkCoverage(coverage);

        service.transitionToDispatched(List.of(shipment.getId()), UUID.randomUUID(), UUID.randomUUID(), BOOKING_BRANCH);

        assertThat(statusAtLookup).containsExactly(ShipmentStatus.MANIFEST_CREATED);
        assertThat(shipment.getExpectedDeliveryDate())
                .isEqualTo(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(2));   // service type: 2 days
    }

    @Test
    @DisplayName("a later leg (hub to hub) keeps the expected delivery set at the first outscan")
    void laterDispatchKeepsFirstOutscanExpectedDelivery() {
        Shipment shipment = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        LocalDate set = LocalDate.of(2026, 12, 5);
        shipment.setExpectedDeliveryDate(set);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));
        ShipmentStatusHistory first = ShipmentStatusHistory.builder().shipmentId(shipment.getId())
                .status(ShipmentStatus.DISPATCHED).changedAt(java.time.Instant.parse("2026-12-03T06:00:00Z")).build();
        when(historyRepository.findAllByCompanyIdAndShipmentIdInAndStatus(COMPANY, List.of(shipment.getId()),
                ShipmentStatus.DISPATCHED)).thenReturn(List.of(first));

        service.transitionToDispatched(List.of(shipment.getId()), UUID.randomUUID(), UUID.randomUUID(), BOOKING_BRANCH);

        assertThat(shipment.getExpectedDeliveryDate()).isEqualTo(set);
    }

    @Test
    @DisplayName("refreshExpectedDelivery counts from the first outscan once there is one, else from the booking date")
    void refreshExpectedDeliveryCountsFromOutscan() {
        Shipment shipment = existingShipment(ShipmentStatus.IN_SCAN);
        shipment.setBookingDate(LocalDate.of(2026, 12, 1));
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        // 23:30 UTC on 3 Dec is 4 Dec in India: the outscan day is the India date.
        ShipmentStatusHistory outscan = ShipmentStatusHistory.builder().shipmentId(shipment.getId())
                .status(ShipmentStatus.DISPATCHED).changedAt(java.time.Instant.parse("2026-12-03T23:30:00Z")).build();
        when(historyRepository.findAllByCompanyIdAndShipmentIdInAndStatus(COMPANY, List.of(shipment.getId()),
                ShipmentStatus.DISPATCHED)).thenReturn(List.of(outscan));

        service.refreshExpectedDelivery(shipment.getId());
        assertThat(shipment.getExpectedDeliveryDate()).isEqualTo(LocalDate.of(2026, 12, 6));

        when(historyRepository.findAllByCompanyIdAndShipmentIdInAndStatus(COMPANY, List.of(shipment.getId()),
                ShipmentStatus.DISPATCHED)).thenReturn(List.of());
        service.refreshExpectedDelivery(shipment.getId());
        assertThat(shipment.getExpectedDeliveryDate()).isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    @DisplayName("markPickedUpForDirectDelivery moves a DISPATCHED shipment straight to IN_SCAN, "
            + "publishing no wallet/commission event")
    void markPickedUpForDirectDeliveryMovesToInScan() {
        Shipment shipment = existingShipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));

        List<Shipment> result = service.markPickedUpForDirectDelivery(List.of(shipment.getId()));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ReceivedAtBranch.class));
    }

    @Test
    @DisplayName("a blank sender name/address/contact is refused")
    void blankSenderRejected() {
        assertThatThrownBy(() -> service.create(command("", "", "")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("sender");
    }

    @Test
    @DisplayName("a missing pickup or delivery pincode is refused")
    void blankPincodeRejected() {
        CreateShipmentCommand withoutPincode = new CreateShipmentCommand(
                BOOKING_BRANCH, null, "", DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(withoutPincode))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("pincode");
    }

    @Test
    @DisplayName("actual weight above the package type's maximum is refused")
    void packageTypeCeilingExceeded() {
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType(new BigDecimal("3.000")));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("exceeds");
    }

    @Test
    @DisplayName("a manually entered shipment number is used verbatim instead of the "
            + "auto-generated one")
    void manualShipmentNumberHonored() {
        Shipment created = service.create(commandWithManualNumber("MANUAL-001"));

        assertThat(created.getShipmentNumber()).isEqualTo("MANUAL-001");
        verify(monthlyShipmentNumberRepository, never()).next(any());
    }

    @Test
    @DisplayName("a manual shipment number already used by this company is refused")
    void manualShipmentNumberDuplicateRejected() {
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, "MANUAL-001")).thenReturn(true);

        assertThatThrownBy(() -> service.create(commandWithManualNumber("MANUAL-001")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already in use");

        verify(shipmentRepository, never()).save(any());
    }

    // ------------------------------------------------------------------- cancel

    @Test
    @DisplayName("a BOOKED shipment can be cancelled")
    void cancelSucceedsFromBooked() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        Shipment cancelled = service.cancel(existing.getId(), "changed my mind");

        assertThat(cancelled.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        verify(historyRepository).save(any());

        org.mockito.ArgumentCaptor<ShipmentEvent.Cancelled> captor =
                org.mockito.ArgumentCaptor.forClass(ShipmentEvent.Cancelled.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(existing.getShipmentNumber());

        // The old/new status pair the Activity Log's automatic filter attaches to this
        // request — see ActivityContext's own doc for why this is set here rather than
        // requiring the filter to know Shipment's domain.
        var activity = com.courier.shared.activity.application.ActivityContext.get();
        assertThat(activity).isNotNull();
        assertThat(activity.oldValue()).containsEntry("status", "BOOKED");
        assertThat(activity.newValue()).containsEntry("status", "CANCELLED");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    /** The YYMM an auto-generated shipment number starts with today, India time. */
    private static String thisMonth() {
        return java.time.format.DateTimeFormatter.ofPattern("yyMM").format(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
    }

    @Test
    @DisplayName("an auto-generated shipment number skips one already typed by hand")
    void autoNumberSkipsTaken() {
        when(monthlyShipmentNumberRepository.next(thisMonth())).thenReturn(7L, 8L);
        when(monthlyShipmentNumberRepository.isTaken(thisMonth() + "0007")).thenReturn(true);

        assertThat(service.create(command()).getShipmentNumber()).isEqualTo(thisMonth() + "0008");
    }

    @Test
    @DisplayName("a cancelled booking's number is issued again before the counter moves")
    void autoNumberReusesReleased() {
        when(monthlyShipmentNumberRepository.takeReleased(any(), any())).thenReturn(Optional.of(3L));

        assertThat(service.create(command()).getShipmentNumber()).isEqualTo(thisMonth() + "0003");
        verify(monthlyShipmentNumberRepository, never()).next(any());
    }

    @Test
    @DisplayName("past 9999 in a month the shipment number grows a digit")
    void autoNumberPast9999() {
        when(monthlyShipmentNumberRepository.next(any())).thenReturn(10000L);

        assertThat(service.create(command()).getShipmentNumber()).isEqualTo(thisMonth() + "10000");
    }

    @Test
    @DisplayName("cancelling a shipment of the old branch series or another month keeps its number")
    void cancelKeepsOtherNumbers() {
        for (String number : List.of("PUNE-000001", "20010001", "MANUAL-1")) {
            Shipment existing = existingShipment(ShipmentStatus.BOOKED);
            existing.setCompanyId(COMPANY);
            existing.setShipmentNumber(number);
            when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

            service.cancel(existing.getId(), "test cleanup");
        }

        verify(shipmentRepository, never()).renameShipmentNumber(any(), any());
        verify(monthlyShipmentNumberRepository, never()).release(any(), any(), org.mockito.ArgumentMatchers.anyLong());
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("cancelling a re-issued number picks a free -CXL name instead of colliding with the earlier cancelled one")
    void cancelRenamesToAFreeName() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setBookingBranchId(UUID.randomUUID());
        existing.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        String number = thisMonth() + "0001";
        existing.setShipmentNumber(number);
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, number + "-CXL")).thenReturn(true);
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, number + "-CXL2")).thenReturn(false);

        service.cancel(existing.getId(), "test cleanup");

        verify(shipmentRepository).renameShipmentNumber(any(), org.mockito.ArgumentMatchers.eq(number + "-CXL2"));
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("a failed delivery attempt sends the shipment back to the branch with the reason, counts it and tells the customer")
    void failedDeliveryAttempt() {
        Shipment existing = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Shipment s = service.markUndelivered(existing.getId(), com.courier.modules.shipment.domain.UndeliveredReason.RECEIVER_NOT_AVAILABLE, " door locked ");

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(s.getFailedAttempts()).isEqualTo(1);
        assertThat(s.isUndeliveredOpen()).isTrue();
        assertThat(s.getUndeliveredNote()).isEqualTo("door locked");
        assertThat(s.isReturnDue()).isFalse();
        var event = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DeliveryFailed.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().shipmentId()).isEqualTo(existing.getId());
    }

    @Test
    @DisplayName("a failed attempt needs a shipment out for delivery, a reason, and a note for 'Other'; the third attempt makes it due for return")
    void failedDeliveryRules() {
        Shipment atBranch = existingShipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(atBranch.getId(), COMPANY)).thenReturn(Optional.of(atBranch));
        assertThatThrownBy(() -> service.markUndelivered(atBranch.getId(), com.courier.modules.shipment.domain.UndeliveredReason.REFUSED, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("out for delivery");

        Shipment out = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(out.getId(), COMPANY)).thenReturn(Optional.of(out));
        assertThatThrownBy(() -> service.markUndelivered(out.getId(), null, null)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.markUndelivered(out.getId(), com.courier.modules.shipment.domain.UndeliveredReason.OTHER, " "))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("note");

        out.setFailedAttempts(2);
        Shipment third = service.markUndelivered(out.getId(), com.courier.modules.shipment.domain.UndeliveredReason.PREMISES_CLOSED, null);
        assertThat(third.getFailedAttempts()).isEqualTo(3);
        assertThat(third.isReturnDue()).isTrue();
    }

    private Shipment openCase() {
        Shipment s = existingShipment(ShipmentStatus.IN_SCAN);
        s.setFailedAttempts(1);
        s.setUndeliveredOpen(true);
        s.setUndeliveredAt(java.time.Instant.now());
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    @DisplayName("the customer's choice: a date within a week to deliver again, or a new address and phone written onto the shipment")
    void deliveryChoices() {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        Shipment s = openCase();

        assertThatThrownBy(() -> service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.REATTEMPT, today.plusDays(9), null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("between today");
        service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.REATTEMPT, today.plusDays(2), null, null);
        assertThat(s.getUndeliveredChoiceDate()).isEqualTo(today.plusDays(2));

        assertThatThrownBy(() -> service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.CHANGE_ADDRESS, null, "short", null))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.CHANGE_ADDRESS, null, "Flat 4, MG Road, Pune", "12345"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("mobile");
        service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.CHANGE_ADDRESS, null, " Flat 4, MG Road, Pune ", "98765 43210");
        assertThat(s.getReceiverAddress()).isEqualTo("Flat 4, MG Road, Pune");
        assertThat(s.getReceiverContact()).isEqualTo("9876543210");
        assertThat(s.getUndeliveredChoice()).isEqualTo(com.courier.modules.shipment.domain.DeliveryChoice.CHANGE_ADDRESS);
        assertThat(s.getUndeliveredChoiceDate()).isNull();
    }

    @Test
    @DisplayName("no choice without an open failed attempt; asking for a return, 3 attempts or a week unanswered flags it for return")
    void choiceRulesAndFlags() {
        Shipment booked = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(booked.getId(), COMPANY)).thenReturn(Optional.of(booked));
        assertThatThrownBy(() -> service.recordDeliveryChoice(booked.getId(), com.courier.modules.shipment.domain.DeliveryChoice.RETURN, null, null, null))
                .isInstanceOf(BusinessRuleException.class);

        java.time.Instant now = java.time.Instant.now();
        Shipment s = openCase();
        assertThat(s.isReturnFlagged(now)).isFalse();
        s.setUndeliveredAt(now.minus(java.time.Duration.ofDays(8)));
        assertThat(s.isReturnFlagged(now)).isTrue();                 // a week with no answer
        s.setUndeliveredAt(now);
        service.recordDeliveryChoice(s.getId(), com.courier.modules.shipment.domain.DeliveryChoice.RETURN, null, null, null);
        assertThat(s.isReturnFlagged(now)).isTrue();                 // the customer asked for it
    }

    @Test
    @DisplayName("return to sender starts the trip back: next stop and delivery branch become the booking branch, ready for a Load Sheet")
    void returnsToSender() {
        Shipment s = openCase();

        Shipment r = service.returnToSender(s.getId(), "3 attempts");

        assertThat(r.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(r.isRto()).isTrue();
        assertThat(r.getRtoStartedAt()).isNotNull();
        assertThat(r.getDeliveryBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(r.getNextLocationId()).isEqualTo(BOOKING_BRANCH);
        assertThat(r.getCurrentLocationId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(r.getManifestId()).isNull();
        assertThat(r.isUndeliveredOpen()).isFalse();
        verify(eventPublisher).publishEvent(org.mockito.ArgumentMatchers.isA(ShipmentEvent.RtoStarted.class));
        verify(eventPublisher, never()).publishEvent(org.mockito.ArgumentMatchers.isA(ShipmentEvent.Returned.class));

        assertThatThrownBy(() -> service.returnToSender(s.getId(), null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already on its way back");

        Shipment booked = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(booked.getId(), COMPANY)).thenReturn(Optional.of(booked));
        assertThatThrownBy(() -> service.returnToSender(booked.getId(), null)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("delivered from its own booking branch, a return waits there to be handed back (no trip)")
    void returnAtTheBookingBranch() {
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        s.setDeliveryBranchId(BOOKING_BRANCH);
        s.setCurrentLocationId(BOOKING_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));

        Shipment r = service.returnToSender(s.getId(), null);

        assertThat(r.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(r.isRto()).isTrue();
    }

    @Test
    @DisplayName("hand back: only once back at the booking branch, with who received it; ends as Returned and tells the customer")
    void handBack() {
        Shipment s = existingShipment(ShipmentStatus.READY_FOR_MANIFEST);
        s.setRto(true);
        s.setCurrentLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.handBackToSender(s.getId(), "Asha", null, null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not back at its booking branch");

        s.setStatus(ShipmentStatus.IN_SCAN);
        s.setCurrentLocationId(BOOKING_BRANCH);
        assertThatThrownBy(() -> service.handBackToSender(s.getId(), " ", null, null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("who received");

        Shipment r = service.handBackToSender(s.getId(), "Asha Shah", "sealed", null);
        assertThat(r.getStatus()).isEqualTo(ShipmentStatus.RETURNED);
        assertThat(r.getRtoHandedTo()).isEqualTo("Asha Shah");
        assertThat(r.getRtoDeliveredAt()).isNotNull();
        verify(eventPublisher).publishEvent(org.mockito.ArgumentMatchers.isA(ShipmentEvent.Returned.class));

        Shipment normal = existingShipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(normal.getId(), COMPANY)).thenReturn(Optional.of(normal));
        assertThatThrownBy(() -> service.handBackToSender(normal.getId(), "x", null, null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not being returned");
    }

    @Test
    @DisplayName("a self drop at another branch: In scan there, delivered from there with the arrival settled once; refused once moved on")
    void selfDropAtAnotherBranch() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        s.setDeliveryBranchId(null);
        s.setManifestId(null);
        UUID other = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        List<com.courier.modules.shipment.domain.ShipmentStatusHistory> rows = new java.util.ArrayList<>();
        when(historyRepository.save(any())).thenAnswer(i -> { rows.add(i.getArgument(0)); return i.getArgument(0); });
        when(historyRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(rows);

        service.receivedBySelfDrop(s.getId(), other);

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(s.getCurrentLocationId()).isEqualTo(other);
        assertThat(s.getDeliveryBranchId()).isEqualTo(other);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getBranchId()).isEqualTo(other);
        assertThatThrownBy(() -> service.receivedBySelfDrop(s.getId(), UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("another branch");

        PaymentMode toPay = mock(PaymentMode.class);
        when(toPay.isCollectAtDelivery()).thenReturn(true);
        when(paymentModeService.getById(s.getPaymentModeId())).thenReturn(toPay);
        com.courier.modules.shipment.domain.ShipmentCharge charge = mock(com.courier.modules.shipment.domain.ShipmentCharge.class);
        when(charge.getNetAmount()).thenReturn(new BigDecimal("35.40"));
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(charge));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.empty());
        UUID boy = UUID.randomUUID();
        assertThat(service.assignOutForDelivery(List.of(s.getId()), boy, null, null, null).results().get(0).success()).isTrue();
        s.forceStatus(ShipmentStatus.IN_SCAN); // the attempt failed; it goes out again
        assertThat(service.assignOutForDelivery(List.of(s.getId()), boy, null, null, null).results().get(0).success()).isTrue();
        var settled = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(settled.capture());
        var toPayEvents = settled.getAllValues().stream().filter(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class::isInstance).toList();
        assertThat(toPayEvents).hasSize(1);
        assertThat(toPayEvents.get(0).toString()).contains(other.toString());
    }

    @Test
    @DisplayName("a self drop adds the receiving branch to a booked shipment's history and nothing once it has moved on")
    void selfDropShowsTheBranch() {
        Shipment booked = existingShipment(ShipmentStatus.BOOKED);
        UUID branch = booked.getBookingBranchId();
        when(shipmentRepository.findByIdWithinCompany(booked.getId(), COMPANY)).thenReturn(Optional.of(booked));
        service.receivedBySelfDrop(booked.getId(), branch);
        var row = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentStatusHistory.class);
        verify(historyRepository).save(row.capture());
        assertThat(row.getValue().getBranchId()).isEqualTo(branch);
        assertThat(row.getValue().getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(row.getValue().getPreviousStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(row.getValue().getRemarks()).startsWith("Self drop: received at ");
        assertThat(booked.getStatus()).isEqualTo(ShipmentStatus.BOOKED);

        Shipment out = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(out.getId(), COMPANY)).thenReturn(Optional.of(out));
        service.receivedBySelfDrop(out.getId(), out.getBookingBranchId());
        verify(historyRepository, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    @DisplayName("marking a return pickup flags the shipment once")
    void markReturnPickup() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        service.markReturnPickup(COMPANY, s.getId());
        service.markReturnPickup(COMPANY, s.getId());
        assertThat(s.isReturnPickup()).isTrue();
        verify(shipmentRepository, org.mockito.Mockito.times(1)).save(s);
    }

    @Test
    @DisplayName("a parcel on its way back cannot be delivered to the receiver")
    void returnCannotBeDelivered() {
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        s.setRto(true);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.deliver(s.getId(), null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("hand it back");
    }

    @Test
    @DisplayName("a new failed attempt clears the previous choice: the customer chooses again")
    void newAttemptClearsChoice() {
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        s.setUndeliveredChoice(com.courier.modules.shipment.domain.DeliveryChoice.REATTEMPT);
        s.setUndeliveredChoiceDate(java.time.LocalDate.now());
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));

        service.markUndelivered(s.getId(), com.courier.modules.shipment.domain.UndeliveredReason.REFUSED, null);

        assertThat(s.getUndeliveredChoice()).isNull();
        assertThat(s.getUndeliveredChoiceDate()).isNull();
    }

    @Test
    @DisplayName("the portal cannot cancel a shipment the hub already handed to a courier")
    void portalCannotCancelAForwardedShipment() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setForwardState("UNKNOWN");
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.cancelFromPortal(existing.getId(), "customer cancelled"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("handed to a courier");
    }

    @Test
    @DisplayName("a DISPATCHED shipment can no longer be cancelled — it has left the branch")
    void cancelRefusedOnceDispatched() {
        Shipment existing = existingShipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.cancel(existing.getId(), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("left the branch");

        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("a cancel with no reason is refused")
    void cancelRefusedWithoutReason() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.cancel(existing.getId(), "   "))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("reason is required");

        verify(shipmentRepository, never()).save(any());
    }

    // ------------------------------------------------------------------- update

    @Test
    @DisplayName("anyone but the company admin edits a shipment only while it is still BOOKED")
    void updateRefusedOnceNotBooked() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment existing = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(0L)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("BOOKED");
    }

    @Test
    @DisplayName("the company admin edits a shipment after delivery: it is re-priced and stays DELIVERED")
    void adminEditsDeliveredShipment() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        assertThat(updated.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(updated.getReceiverName()).isEqualTo("Rahul Verma (updated)");
        verify(chargeRepository).save(any());
    }

    @Test
    @DisplayName("bulk booking date: moves booking + expected delivery only; cancelled refused, same date unchanged; charges and wallet untouched")
    void bulkBookingDate() {
        Shipment booked = existingShipment(ShipmentStatus.BOOKED);
        Shipment delivered = existingShipment(ShipmentStatus.DELIVERED);
        Shipment cancelled = existingShipment(ShipmentStatus.CANCELLED);
        Shipment sameDay = existingShipment(ShipmentStatus.BOOKED);
        LocalDate day = LocalDate.of(2026, 8, 2);
        sameDay.setBookingDate(day);
        for (Shipment x : List.of(booked, delivered, cancelled, sameDay)) {
            when(shipmentRepository.findByIdWithinCompany(x.getId(), COMPANY)).thenReturn(Optional.of(x));
        }
        UUID missing = UUID.randomUUID();

        List<ShipmentService.BookingDateChange> out = service.changeBookingDate(
                List.of(booked.getId(), delivered.getId(), cancelled.getId(), sameDay.getId(), missing), day);

        assertThat(out).extracting(ShipmentService.BookingDateChange::outcome)
                .containsExactly("CHANGED", "CHANGED", "REFUSED", "UNCHANGED", "REFUSED");
        assertThat(booked.getBookingDate()).isEqualTo(day);
        assertThat(booked.getExpectedDeliveryDate()).isEqualTo(day.plusDays(2));
        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(cancelled.getBookingDate()).isEqualTo(LocalDate.of(2026, 7, 30));
        verify(shipmentRepository, org.mockito.Mockito.times(2)).save(any());
        verify(chargeRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("bulk booking date: a branch manager moves only BOOKED ones; a future date is refused")
    void bulkBookingDateRules() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment manifested = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(manifested.getId(), COMPANY)).thenReturn(Optional.of(manifested));
        assertThat(service.changeBookingDate(List.of(manifested.getId()), LocalDate.of(2026, 8, 2)))
                .singleElement().satisfies(r -> {
                    assertThat(r.outcome()).isEqualTo("REFUSED");
                    assertThat(r.message()).contains("BOOKED");
                });
        assertThatThrownBy(() -> service.changeBookingDate(List.of(manifested.getId()),
                LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(1)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("future");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("not even the company admin edits a cancelled shipment")
    void adminCannotEditCancelledShipment() {
        Shipment existing = existingShipment(ShipmentStatus.CANCELLED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(0L)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancelled");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("after booking, an edit may not switch the payment mode")
    void adminCannotSwitchPaymentModeAfterBooking() {
        Shipment existing = existingShipment(ShipmentStatus.IN_SCAN);
        existing.setPaymentModeId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(0L)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("payment mode");
        verify(shipmentRepository, never()).save(any());
    }

    // ------------------------------------------------ edit a booking from its proforma (QA IS015)

    private com.courier.modules.shipment.domain.ShipmentCharge invoicedCharge(Shipment s) {
        // Freight 400, Other Charges 45 holding a zone card's fuel of 20, GST 18% of 445 = 80.10.
        com.courier.modules.shipment.domain.ShipmentCharge c = com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .freight(new BigDecimal("400.00")).fuelCharge(BigDecimal.ZERO).insuranceCharge(BigDecimal.ZERO)
                .odaCharge(BigDecimal.ZERO).otherCharges(new BigDecimal("45.00")).cardFuelCharge(new BigDecimal("20.00"))
                .gstAmount(new BigDecimal("80.10")).roundOff(BigDecimal.ZERO).netAmount(new BigDecimal("525.10")).build();
        c.setShipmentId(s.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(c));
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).gstPercentage(new BigDecimal("18")).roundOffRule("NONE")
                .netAmountMaxDecreasePercent(new BigDecimal("10")).netAmountMaxIncreasePercent(new BigDecimal("50")).build());
        return c;
    }

    private static ShipmentService.InvoiceBookingEdit chargesEdit(ShipmentService.InvoiceCharges charges, String reason) {
        return new ShipmentService.InvoiceBookingEdit(null, null, null, null, charges, reason);
    }

    @Test
    @DisplayName("proforma edit: changed charge columns go on the booking, GST worked out again, kept as a typed amount with the reason")
    void invoiceEditPutsChargesOnTheBooking() {
        signedIn(Roles.OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var c = invoicedCharge(s);

        service.editFromInvoice(s.getId(), "PF/12", chargesEdit(new ShipmentService.InvoiceCharges(null, null, null, null,
                new BigDecimal("30"), null, null, new BigDecimal("10")), " fuel was billed under other "));

        // Fuel 20 -> 30 (+10), Other 25 -> 10 (-15): taxable -5, GST -0.90.
        assertThat(c.getFuelCharge()).isEqualByComparingTo("30");
        assertThat(c.getCardFuelCharge()).isNull();
        assertThat(c.getOtherCharges()).isEqualByComparingTo("10");
        assertThat(c.getFreight()).isEqualByComparingTo("400");
        assertThat(c.getGstAmount()).isEqualByComparingTo("79.20");
        assertThat(c.getNetAmount()).isEqualByComparingTo("519.20");
        assertThat(c.getNetAmount().subtract(c.getGstAmount()).subtract(c.getFreight()).subtract(c.getFuelCharge()))
                .isEqualByComparingTo("10");   // the invoice's Other column
        assertThat(c.getSystemNetAmount()).isEqualByComparingTo("525.10");
        assertThat(c.getFinalAmountReason()).isEqualTo("Proforma PF/12: fuel was billed under other");
        verify(chargeRepository).save(c);
        verify(auditService).record(eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_UPDATED), any(), eq(s.getId()),
                org.mockito.ArgumentMatchers.argThat((Map<String, Object> m) -> "PF/12".equals(m.get("invoiceNumber"))
                        && "525.1".equals(m.get("previousNetAmount")) && "519.2".equals(m.get("netAmount"))));
        verify(shipmentRepository, never()).save(any());   // no booking field changed
    }

    @Test
    @DisplayName("proforma edit: Other is read without the booking's rounding, as the proforma shows it")
    void invoiceEditOtherLeavesRoundingOut() {
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var c = invoicedCharge(s);
        c.setNetAmount(c.getNetAmount().add(new BigDecimal("1.90")));
        c.setRoundOff(c.getRoundOff().add(new BigDecimal("1.90")));
        BigDecimal otherCharges = c.getOtherCharges();

        // 25 is what the proforma shows under Other: sent back unchanged, it changes nothing.
        service.editFromInvoice(s.getId(), "PF/1", chargesEdit(new ShipmentService.InvoiceCharges(
                null, null, null, null, null, null, null, new BigDecimal("25")), "same"));

        assertThat(c.getOtherCharges()).isEqualByComparingTo(otherCharges);
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("proforma edit: charges need a reason, stay within the final-amount limits and never go below 0")
    void invoiceEditChargeRules() {
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var c = invoicedCharge(s);

        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), "PF/1", chargesEdit(new ShipmentService.InvoiceCharges(
                new BigDecimal("410"), null, null, null, null, null, null, null), " ")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), "PF/1", chargesEdit(new ShipmentService.InvoiceCharges(
                new BigDecimal("100"), null, null, null, null, null, null, null), "discount")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 10% below");
        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), "PF/1", chargesEdit(new ShipmentService.InvoiceCharges(
                null, null, null, null, null, null, new BigDecimal("-1"), null), "x")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("below 0");
        assertThat(c.getNetAmount()).isEqualByComparingTo("525.10");
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("proforma edit: a booking paid at booking keeps its charges (the booking edit screen settles the payment)")
    void invoiceEditRefusesPaidBooking() {
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        invoicedCharge(s);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));

        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), "PF/1", chargesEdit(new ShipmentService.InvoiceCharges(
                new BigDecimal("410"), null, null, null, null, null, null, null), "rate")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("paid at booking");
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("proforma edit: billing staff change the consignee and pieces of a delivered booking through the booking edit")
    void invoiceEditChangesBookingFields() {
        signedIn(Roles.OPERATOR);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        s.setDeclaredValue(new BigDecimal("1000"));
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.empty());

        Shipment updated = service.editFromInvoice(s.getId(), "PF/1",
                new ShipmentService.InvoiceBookingEdit("  Ravi Traders ", null, null, 3, null, null));

        assertThat(updated.getReceiverName()).isEqualTo("Ravi Traders");
        assertThat(updated.getNumberOfPackages()).isEqualTo(3);
        assertThat(updated.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(updated.getDeliveryPincode()).isEqualTo(DELIVERY_PINCODE);
        verify(auditService).record(eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_UPDATED), any(), eq(s.getId()),
                org.mockito.ArgumentMatchers.argThat((Map<String, Object> m) -> "proforma".equals(m.get("source"))));
    }

    @Test
    @DisplayName("proforma edit: a bad pincode, or a weight for a booking of several parcels, is refused")
    void invoiceEditFieldRules() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), null,
                new ShipmentService.InvoiceBookingEdit(null, "4110", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("6 digits");
        when(itemRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(
                com.courier.modules.shipment.domain.ShipmentItem.builder().itemName("A").weight(BigDecimal.ONE).build(),
                com.courier.modules.shipment.domain.ShipmentItem.builder().itemName("B").weight(BigDecimal.ONE).build()));
        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), null,
                new ShipmentService.InvoiceBookingEdit(null, null, new BigDecimal("7"), null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("2 parcels");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("IS011: a zone card's fuel and FOV are kept apart on the charge row; Other Charges and the net amount do not change")
    void zoneCardFuelAndFovKeptApartNetUnchanged() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        service.create(command());
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO)
                        .withCardCharges(new FreightCalculationResult.CardCharges(new BigDecimal("50.00"), new BigDecimal("20.00"),
                                new BigDecimal("30.00"), new BigDecimal("12.50"), new BigDecimal("100.00"))));
        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        var plain = captor.getAllValues().get(0);
        var card = captor.getAllValues().get(1);
        assertThat(card.getCardFuelCharge()).isEqualByComparingTo("12.50");
        assertThat(card.getCardFovCharge()).isEqualByComparingTo("100");
        assertThat(card.getDocketCharge()).isEqualByComparingTo("50");
        assertThat(plain.getCardFuelCharge()).isNull();
        assertThat(card.getNetAmount()).isEqualByComparingTo(plain.getNetAmount());
        assertThat(card.getOtherCharges()).isEqualByComparingTo(plain.getOtherCharges());
        assertThat(card.getFuelCharge()).isEqualByComparingTo(plain.getFuelCharge());
        assertThat(card.getInsuranceCharge()).isEqualByComparingTo(plain.getInsuranceCharge());
        assertThat(card.getGstAmount()).isEqualByComparingTo(plain.getGstAmount());
        assertThat(card.getTotalCommission()).isEqualByComparingTo(plain.getTotalCommission());
    }

    // ------------------------------------------- payment mode switch, at any status

    private static final UUID PAID_MODE = UUID.randomUUID();
    private static final UUID TO_PAY_MODE = UUID.randomUUID();

    /** A shipment of {@code status} booked under {@code from}, with a stored charge of 150.00 and a 1000.00 wallet. */
    private Shipment switchable(ShipmentStatus status, boolean fromPaid) {
        Shipment s = existingShipment(status);
        s.setPaymentModeId(fromPaid ? PAID_MODE : TO_PAY_MODE);
        PaymentMode paid = paymentMode(true);
        paid.setId(PAID_MODE);
        paid.setName("Paid");
        PaymentMode toPay = paymentMode(false);
        toPay.setId(TO_PAY_MODE);
        toPay.setName("To Pay");
        when(paymentModeService.getById(PAID_MODE)).thenReturn(paid);
        when(paymentModeService.getById(TO_PAY_MODE)).thenReturn(toPay);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        com.courier.modules.shipment.domain.ShipmentCharge stored = com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .netAmount(new BigDecimal("150.00")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(any())).thenReturn(wallet);
        return s;
    }

    @Test
    @DisplayName("TO_PAY -> PAID after arrival credits back the delivery branch's TO_PAY debit and debits the booking branch")
    void toPayToPaidAfterArrivalMovesTheFreightToTheBookingBranch() {
        Shipment s = switchable(ShipmentStatus.OUT_FOR_DELIVERY, false);

        Shipment saved = service.changePaymentMode(s.getId(), null, PAID_MODE);

        assertThat(saved.getPaymentModeId()).isEqualTo(PAID_MODE);
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(walletService);
        order.verify(walletService).refundToPayReceiptDebit(any());
        var debit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.finance.application.command.BookingDebitCommand.class);
        order.verify(walletService).debitForBooking(debit.capture());
        assertThat(debit.getValue().branchId()).isEqualTo(BOOKING_BRANCH);
        verify(walletService, never()).refundBookingDebit(any());
        verify(walletService, never()).debitForToPayReceivedAtBranch(any());
    }

    @Test
    @DisplayName("PAID -> TO_PAY after arrival refunds the booking branch, takes back its commission and debits the delivery branch")
    void paidToToPayAfterArrivalMovesTheFreightToTheDeliveryBranch() {
        Shipment s = switchable(ShipmentStatus.IN_SCAN, true);

        service.changePaymentMode(s.getId(), null, TO_PAY_MODE);

        verify(walletService).refundBookingDebit(any());
        verify(walletService).reverseBookingCommission(any());
        var debit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.finance.application.command.CodDeliveryDebitCommand.class);
        verify(walletService).debitForToPayReceivedAtBranch(debit.capture());
        assertThat(debit.getValue().branchId()).isEqualTo(DELIVERY_BRANCH);
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("PAID -> TO_PAY in transit only refunds the booking branch: the delivery branch is debited on arrival as usual")
    void paidToToPayInTransitLeavesTheDeliveryBranch() {
        Shipment s = switchable(ShipmentStatus.DISPATCHED, true);

        service.changePaymentMode(s.getId(), null, TO_PAY_MODE);

        verify(walletService).refundBookingDebit(any());
        verify(walletService, never()).debitForToPayReceivedAtBranch(any());
    }

    @Test
    @DisplayName("PAID -> TO_PAY after the delivery commissions ran keeps the booking branch's commission")
    void paidToToPayAfterCommissionsKeepsTheCommission() {
        Shipment s = switchable(ShipmentStatus.DELIVERED, true);
        s.setCommissionCredited(true);

        service.changePaymentMode(s.getId(), null, TO_PAY_MODE);

        verify(walletService, never()).reverseBookingCommission(any());
        verify(walletService).debitForToPayReceivedAtBranch(any());
    }

    @Test
    @DisplayName("TO_PAY -> PAID after arrival credits the booking branch's commission it would have earned on arrival")
    void toPayToPaidAfterArrivalCreditsTheArrivalCommission() {
        Shipment s = switchable(ShipmentStatus.IN_SCAN, false);
        when(branchService.instantCommissionOf(BOOKING_BRANCH)).thenReturn(true);

        service.changePaymentMode(s.getId(), null, PAID_MODE);

        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(
                org.mockito.ArgumentMatchers.<Object>argThat(e -> e instanceof ShipmentEvent.InScanCommissionEarned));
    }

    @Test
    @DisplayName("a cancelled shipment's payment mode is not switched: its wallet entries were already reversed")
    void cancelledShipmentIsNotSwitched() {
        Shipment s = switchable(ShipmentStatus.CANCELLED, true);

        assertThatThrownBy(() -> service.changePaymentMode(s.getId(), null, TO_PAY_MODE))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancelled");
        verify(walletService, never()).refundBookingDebit(any());
    }

    @Test
    @DisplayName("the switch is offered after booking too")
    void switchIsOfferedAfterBooking() {
        Shipment s = switchable(ShipmentStatus.DELIVERED, false);
        PaymentMode paid = paymentModeService.getById(PAID_MODE);
        paid.activate();
        when(paymentModeService.search(any(), any())).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(paid)));

        var options = service.paymentModeChangeOptions(s.getId());

        assertThat(options.targets()).extracting(t -> t.id()).containsExactly(PAID_MODE);
        assertThat(options.targets().get(0).deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(options.targets().get(0).deliveryWalletAmount()).isEqualByComparingTo("150.00");
    }

    @Test
    @DisplayName("re-pricing a paid booking refunds the old wallet debit and debits the new net, so the wallet moves by the difference")
    void editOfPaidBookingPostsTheDifference() {
        Shipment existing = existingShipment(ShipmentStatus.DISPATCHED);
        existing.setPaymentModeId(PAYMENT_MODE);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        com.courier.modules.shipment.domain.ShipmentCharge stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("150.00")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        com.courier.modules.finance.domain.WalletTransaction refund = mock(com.courier.modules.finance.domain.WalletTransaction.class);
        when(refund.getAmount()).thenReturn(new BigDecimal("150.00"));
        when(walletService.refundBookingDebit(any())).thenReturn(List.of(refund));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        service.update(existing.getId(), updateCommand(0L));

        var debit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.finance.application.command.BookingDebitCommand.class);
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(walletService);
        order.verify(walletService).refundBookingDebit(any());
        order.verify(walletService).debitForBooking(debit.capture());
        assertThat(debit.getValue().amount()).isEqualByComparingTo(stored.getNetAmount());
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<java.util.Map<String, Object>> details = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_UPDATED),
                any(), any(), details.capture());
        assertThat(details.getValue()).containsEntry("previousNetAmount", "150.00")
                .containsEntry("wallet", "debited " + stored.getNetAmount().subtract(new BigDecimal("150.00")).toPlainString());
    }

    @Test
    @DisplayName("an edit that leaves the net unchanged does not touch the wallet")
    void editWithSameNetLeavesTheWallet() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setPaymentModeId(PAYMENT_MODE);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        com.courier.modules.shipment.domain.ShipmentCharge stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().build();
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        // First edit sets the net; the second, with the same input, must find it unchanged.
        service.update(existing.getId(), updateCommand(0L));
        org.mockito.Mockito.clearInvocations(walletService);

        service.update(existing.getId(), updateCommand(0L));

        verify(walletService, never()).refundBookingDebit(any());
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("a stale version on update is refused as a conflict")
    void staleVersionRejected() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(99L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    @DisplayName("updating a still-BOOKED shipment re-prices it and replaces the charge row")
    void updateReprices() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.empty());
        PricingResult repricedResult = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(repricedResult);

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        assertThat(updated.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(updated.getReceiverName()).isEqualTo("Rahul Verma (updated)");
        verify(chargeRepository).save(any());
        verify(itemRepository).deleteAllByShipmentIdAndCompanyId(existing.getId(), COMPANY);
    }

    @Test
    @DisplayName("update looks up the delivery time before changing the shipment (a platform-master query must not flush it)")
    void updateLooksUpDeliveryTimeBeforeChangingTheShipment() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        String receiverBefore = existing.getReceiverName();
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        var coverage = org.mockito.Mockito.mock(com.courier.modules.districtfreight.domain.NetworkCoveragePort.class);
        java.util.List<String> receiverAtLookup = new java.util.ArrayList<>();
        when(coverage.coverage(any(), any(), any())).thenAnswer(inv -> {
            receiverAtLookup.add(existing.getReceiverName());
            return Optional.empty();
        });
        service.setNetworkCoverage(coverage);

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        assertThat(receiverAtLookup).containsExactly(receiverBefore);   // still unchanged when the lookup ran
        assertThat(updated.getReceiverName()).isEqualTo("Rahul Verma (updated)");
    }

    // ------------------------------------------------ edit on the booking screen (V233)

    private static com.courier.modules.shipment.application.command.ShipmentEditForm editForm(String number, UUID branch, UUID client,
            String finalAmount, String reason, com.courier.modules.shipment.domain.ShipmentPayment.Method method) {
        return new com.courier.modules.shipment.application.command.ShipmentEditForm(number, branch, client, null, "U-7", false, null,
                finalAmount == null ? null : new BigDecimal(finalAmount), reason, method, null, null, null, null, null, null, null);
    }

    private static com.courier.modules.shipment.application.command.ShipmentEditForm freightForm(String freight, String reason) {
        return new com.courier.modules.shipment.application.command.ShipmentEditForm(null, null, null, null, null, false, null,
                null, reason, null, null, null, null, null, null, new BigDecimal(freight), null);
    }

    private static UpdateShipmentCommand withForm(com.courier.modules.shipment.application.command.ShipmentEditForm form) {
        return withForm(form, null);
    }

    private static UpdateShipmentCommand withForm(com.courier.modules.shipment.application.command.ShipmentEditForm form, BigDecimal other) {
        UpdateShipmentCommand c = updateCommand(0L);
        return new UpdateShipmentCommand(c.expectedVersion(), c.pickupPincode(), c.deliveryPincode(), c.senderName(), c.senderAddress(),
                c.senderContact(), c.receiverName(), c.receiverAddress(), c.receiverContact(), c.serviceTypeId(), c.packageTypeId(),
                c.paymentModeId(), c.shipmentType(), c.bookingDate(), c.declaredValue(), c.numberOfPackages(), c.remarks(), other,
                null, null, c.items(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, form);
    }

    /** An old-software import: 5 kg, charged on 115 kg, without parcel rows. */
    private Shipment importedCharged115() {
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        editable(s, false);
        s.setLegacyOrderId("278342");
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.OLD_SOFTWARE);
        s.setActualWeight(new BigDecimal("5.000"));
        s.setVolumetricWeight(BigDecimal.ZERO);
        s.setChargeableWeight(new BigDecimal("115.000"));
        s.setMinWeightApplied(null);
        when(itemRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());
        return s;
    }

    private static com.courier.modules.shipment.application.command.ShipmentEditForm chargedOn(String kg) {
        return new com.courier.modules.shipment.application.command.ShipmentEditForm(null, null, null, null, null, false, null,
                null, null, null, null, null, null, null, null, null, kg == null ? null : new BigDecimal(kg));
    }

    @Test
    @DisplayName("An imported shipment's charged weight is corrected on the edit page, with its price kept")
    void editCorrectsAnImportedChargedWeight() {
        Shipment s = importedCharged115();
        BigDecimal net = chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY).orElseThrow().getNetAmount();

        service.update(s.getId(), withForm(chargedOn("7")));

        assertThat(s.getChargeableWeight()).isEqualByComparingTo("7");
        assertThat(s.getActualWeight()).isEqualByComparingTo("5");
        assertThat(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY).orElseThrow().getNetAmount()).isEqualByComparingTo(net);
    }

    @Test
    @DisplayName("An imported shipment's charged weight and freight are corrected in one save")
    void editCorrectsAnImportedWeightAndFreight() {
        Shipment s = importedCharged115();

        service.update(s.getId(), withForm(new com.courier.modules.shipment.application.command.ShipmentEditForm(null, null, null, null,
                null, false, null, null, "Wrong weight", null, null, null, null, null, null, new BigDecimal("210"), new BigDecimal("7"))));

        assertThat(s.getChargeableWeight()).isEqualByComparingTo("7");
        assertThat(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY).orElseThrow().getFreight()).isEqualByComparingTo("210");
    }

    @Test
    @DisplayName("An imported shipment's charged weight stays when the edit does not change it")
    void editKeepsAnImportedChargedWeight() {
        Shipment s = importedCharged115();

        service.update(s.getId(), withForm(chargedOn(null)));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("115");
        service.update(s.getId(), withForm(chargedOn("115")));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("115");
    }

    @Test
    @DisplayName("An imported shipment is never charged below its own weight, and a part kg goes to the next full kg")
    void importedChargedWeightIsAtLeastTheParcels() {
        Shipment s = importedCharged115();

        service.update(s.getId(), withForm(chargedOn("2")));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("5");
        service.update(s.getId(), withForm(chargedOn("6.2")));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("7");
    }

    @Test
    @DisplayName("A typed charged weight is ignored on a shipment that was not imported")
    void typedChargedWeightOnlyForImports() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, false);

        service.update(s.getId(), withForm(chargedOn("115")));

        assertThat(s.getChargeableWeight()).isEqualByComparingTo("5");
    }

    /** A shipment whose charge row is priced by a first edit, so a second edit starts from a consistent saved state. */
    private com.courier.modules.shipment.domain.ShipmentCharge editable(Shipment s, boolean paid) {
        s.setPaymentModeId(PAYMENT_MODE);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(paid));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("100000.00"));
        when(walletService.getForBranch(any())).thenReturn(wallet);
        service.update(s.getId(), updateCommand(0L));
        org.mockito.Mockito.clearInvocations(walletService, chargeRepository, shipmentRepository, auditService);
        return stored;
    }

    private com.courier.modules.finance.domain.WalletTransaction standingDebit(BigDecimal amount) {
        var refund = mock(com.courier.modules.finance.domain.WalletTransaction.class);
        when(refund.getAmount()).thenReturn(amount);
        when(walletService.refundBookingDebit(any())).thenReturn(List.of(refund));
        return refund;
    }

    @Test
    @DisplayName("edit form: a branch user may change the final amount of a BOOKED shipment within the booking limits; the wallet follows")
    void branchUserChangesFinalAmount() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, true);
        netAmountLimits("10", "50", "18");
        service.update(s.getId(), updateCommand(0L));
        signedIn(Roles.OPERATOR);
        BigDecimal system = stored.getNetAmount();
        standingDebit(system);
        BigDecimal typed = system.add(BigDecimal.TEN);

        service.update(s.getId(), withForm(editForm(null, null, null, typed.toPlainString(), "agreed", null)));

        assertThat(stored.getNetAmount()).isEqualByComparingTo(typed);
        assertThat(stored.getSystemNetAmount()).isEqualByComparingTo(system);
        assertThat(stored.getFinalAmountReason()).isEqualTo("agreed");
        assertThat(s.getUcode()).isEqualTo("U-7");
        verify(walletService).debitForBooking(org.mockito.ArgumentMatchers.argThat(d -> d.amount().compareTo(typed) == 0));

        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, null, null,
                system.multiply(BigDecimal.TEN).toPlainString(), "too much", null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 50% above");
    }

    @Test
    @DisplayName("edit form: a typed freight is saved as typed; GST and the total follow it, within the booking limits and with a reason")
    void typedFreightPutsGstAndTotalRight() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, false);
        netAmountLimits("10", "50", "18");
        service.update(s.getId(), updateCommand(0L));
        BigDecimal system = stored.getNetAmount();
        BigDecimal freight = stored.getFreight();
        BigDecimal gst = stored.getGstAmount();
        BigDecimal rest = system.subtract(freight).subtract(gst).subtract(stored.getRoundOff());
        BigDecimal typed = freight.add(new BigDecimal("10.25"));

        assertThatThrownBy(() -> service.update(s.getId(), withForm(freightForm(typed.toPlainString(), " "))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason for changing the freight");
        service.update(s.getId(), withForm(freightForm(typed.toPlainString(), " agreed on call ")));

        assertThat(stored.getFreight()).isEqualByComparingTo(typed);
        assertThat(stored.getGstAmount()).isEqualByComparingTo(gst.add(new BigDecimal("1.845")));   // 18% of 10.25
        assertThat(stored.getFreight().add(stored.getGstAmount()).add(rest).add(stored.getRoundOff()))
                .isEqualByComparingTo(stored.getNetAmount());
        assertThat(stored.getSystemNetAmount()).isEqualByComparingTo(system);
        assertThat(stored.getFinalAmountReason()).isEqualTo("agreed on call");

        // Sent back as the screen does when nothing is changed: kept, though it is above the calculated freight.
        service.update(s.getId(), withForm(editForm(null, null, null, stored.getNetAmount().toPlainString(), "agreed on call", null)));
        assertThat(stored.getFreight()).isEqualByComparingTo(typed);

        assertThatThrownBy(() -> service.update(s.getId(), withForm(freightForm(freight.multiply(BigDecimal.TEN).toPlainString(), "x"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 50% above");

        service.update(s.getId(), withForm(freightForm(freight.toPlainString(), null)));   // the calculated freight again
        assertThat(stored.getNetAmount()).isEqualByComparingTo(system);
        assertThat(stored.getFinalAmountReason()).isNull();
    }

    @Test
    @DisplayName("edit: an agreed final amount stays while the calculated amount is the same, and goes when the price changes")
    void agreedFinalAmountStaysOrGoes() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, false);
        BigDecimal system = stored.getNetAmount();
        stored.setSystemNetAmount(system);
        stored.setNetAmount(new BigDecimal("999"));   // outside today's limits: agreed earlier
        stored.setFinalAmountReason("old deal");

        service.update(s.getId(), updateCommand(0L));
        assertThat(stored.getNetAmount()).isEqualByComparingTo("999");
        service.update(s.getId(), withForm(editForm(null, null, null, "999", null, null)));
        assertThat(stored.getNetAmount()).isEqualByComparingTo("999");
        assertThat(stored.getFinalAmountReason()).isEqualTo("old deal");

        PricingResult dearer = pricingResult(new BigDecimal("300.00"));
        when(pricingEngine.calculate(any())).thenReturn(dearer);
        service.update(s.getId(), updateCommand(0L));
        assertThat(stored.getNetAmount()).isNotEqualByComparingTo("999");
        assertThat(stored.getSystemNetAmount()).isNull();
        assertThat(stored.getFinalAmountReason()).isNull();
    }

    @Test
    @DisplayName("edit form: a shipment cannot be moved to a branch it crosses through")
    void newBookingBranchIsNotACrossingBranch() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, false);
        UUID newBranch = UUID.randomUUID();
        when(crossingService.routeOf(s.getId())).thenReturn(List.of(
                com.courier.modules.crossing.domain.CrossingDetail.builder().branchId(newBranch).build()));

        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, newBranch, null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("its own booking branch");
    }

    @Test
    @DisplayName("edit form: the admin corrects number and branch while BOOKED; the debit is returned under the old and made under the new")
    void adminCorrectsNumberAndBranch() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, true);
        standingDebit(stored.getNetAmount());
        UUID newBranch = UUID.randomUUID();
        when(branchService.getById(newBranch)).thenReturn(Branch.builder().branchCode("NSK").city("Nashik").build());

        service.update(s.getId(), withForm(editForm(" NSK-000009 ", newBranch, null, null, null, null)));

        assertThat(s.getShipmentNumber()).isEqualTo("NSK-000009");
        assertThat(s.getBookingBranchId()).isEqualTo(newBranch);
        assertThat(s.getFromCity()).isEqualTo("Nashik");
        assertThat(s.getCurrentLocationId()).isEqualTo(newBranch);
        verify(shipmentRepository).correctNumberAndBranch(any(), org.mockito.ArgumentMatchers.eq("NSK-000009"), any());
        verify(walletService).refundBookingDebit(org.mockito.ArgumentMatchers.argThat(r -> r.shipmentNumber().equals("SHP2607300000001")));
        verify(walletService).debitForBooking(org.mockito.ArgumentMatchers.argThat(d -> d.shipmentNumber().equals("NSK-000009")
                && d.branchId().equals(newBranch) && d.amount().compareTo(stored.getNetAmount()) == 0));
    }

    @Test
    @DisplayName("edit form: number and branch are refused for branch staff, after BOOKED, and when the number is taken")
    void numberAndBranchRefusals() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, false);
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, "TAKEN")).thenReturn(true);
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm("TAKEN", null, null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already in use");

        s.setStatus(ShipmentStatus.IN_SCAN);
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm("NEW-1", null, null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("only while the shipment is BOOKED");

        s.setStatus(ShipmentStatus.BOOKED);
        signedIn(Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, UUID.randomUUID(), null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the company admin");
        verify(shipmentRepository, never()).correctNumberAndBranch(any(), any(), any());
    }

    @Test
    @DisplayName("a portal shipment keeps its price on any edit; only the admin, with a reason, types another amount; no wallet moves")
    void portalShipmentKeepsItsPrice() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        s.setPaymentModeId(PAYMENT_MODE);
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.PORTAL);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("160"))
                .gstAmount(new BigDecimal("28.80")).netAmount(new BigDecimal("189")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));

        s.setDefaultRate(true);
        service.update(s.getId(), updateCommand(0L));
        assertThat(s.getReceiverName()).isEqualTo("Rahul Verma (updated)");
        assertThat(stored.getNetAmount()).isEqualByComparingTo("189");
        assertThat(s.isDefaultRate()).as("a kept price keeps its default-rate mark").isTrue();
        org.mockito.Mockito.verifyNoInteractions(freightCalculationService);

        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, null, null, "250", " ", null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
        service.update(s.getId(), withForm(editForm(null, null, null, "250", "extra weight", null)));
        assertThat(stored.getNetAmount()).isEqualByComparingTo("250");
        assertThat(stored.getSystemNetAmount()).isEqualByComparingTo("189");

        BigDecimal freightBefore = stored.getFreight();
        BigDecimal netBefore = stored.getNetAmount();
        service.update(s.getId(), withForm(freightForm(freightBefore.add(new BigDecimal("100")).toPlainString(), "more")));
        assertThat(stored.getFreight()).isEqualByComparingTo(freightBefore.add(new BigDecimal("100")));
        assertThat(stored.getNetAmount()).isGreaterThanOrEqualTo(netBefore.add(new BigDecimal("100")));
        assertThat(stored.getSystemNetAmount()).isEqualByComparingTo("189");

        signedIn(Roles.OPERATOR);
        assertThatThrownBy(() -> service.update(s.getId(), withForm(freightForm("10", "x"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the company admin");
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, null, null, "300", "x", null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the company admin");
        verify(walletService, never()).refundBookingDebit(any());
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("an invoiced shipment: branch staff cannot change its amount, the admin can; the edit form warns")
    void invoicedShipmentAmount() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, false);
        var lookup = mock(ShipmentEditLookup.class);
        when(lookup.invoiceNumber(COMPANY, s.getId())).thenReturn("INV-12");
        when(lookup.walletEntryTypes(any(), any())).thenReturn(Set.of());
        service.setEditLookup(lookup);
        var form = service.editForm(s.getId());
        assertThat(form.warnings()).singleElement().asString().contains("INV-12");
        assertThat(form.locks()).doesNotContainKeys("charges", "amount", "shipmentNumber");
        PricingResult dearer = pricingResult(new BigDecimal("300.00"));
        when(pricingEngine.calculate(any())).thenReturn(dearer);

        signedIn(Roles.OPERATOR);
        assertThat(service.editForm(s.getId()).locks()).containsKeys("charges", "amount", "finalAmount", "businessCustomerId");
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, null, null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("INV-12");
        assertThatThrownBy(() -> service.update(s.getId(), withForm(freightForm("9999", "x"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("INV-12");
        signedIn(Roles.COMPANY_ADMIN);
        service.update(s.getId(), withForm(editForm(null, null, null, null, null, null)));
    }

    @Test
    @DisplayName("international edit: saves details and charges on the stored rows, switches the payment mode with the bill type, needs the version")
    void updateInternational() {
        Shipment s = international();
        var stored = intlCharge("1000");
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        PaymentMode credit = creditMode();
        credit.setCompanyId(COMPANY);
        when(paymentModeRepository.findAll()).thenReturn(List.of(credit));
        var log = mock(ShipmentChangeLog.class);
        service.setChangeLog(log);
        Shipment next = internationalDetails("CREDIT", "CREDIT");

        assertThatThrownBy(() -> service.updateInternational(s.getId(), 99L, next, intlCharge("1500"), List.of(), true))
                .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);

        service.updateInternational(s.getId(), s.getVersion(), next, intlCharge("1500"), List.of(), true);

        assertThat(s.getReceiverName()).isEqualTo("New Receiver");
        assertThat(s.getShipmentNumber()).isEqualTo("AWB123");
        assertThat(s.getPaymentModeId()).isEqualTo(credit.getId());
        assertThat(stored.getNetAmount()).isEqualByComparingTo("1500");
        verify(itemRepository).deleteAllByShipmentIdAndCompanyId(s.getId(), COMPANY);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<java.util.Map<String, String>> after = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        verify(log).record(eq(COMPANY), eq(s.getId()), any(), after.capture(), eq("INTERNATIONAL"));
        assertThat(after.getValue()).containsEntry("Total amount", "1500").containsEntry("KYC number", "…234F");
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("international edit: only while BOOKED; on an invoice only the admin changes the amount; a domestic one is not found")
    void updateInternationalRefused() {
        Shipment s = international();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(intlCharge("1000")));
        var lookup = mock(ShipmentEditLookup.class);
        when(lookup.invoiceNumber(COMPANY, s.getId())).thenReturn("INV-12");
        service.setEditLookup(lookup);
        Shipment next = internationalDetails("CASH", "CASH");

        signedIn("BOOKING_OPERATOR");
        assertThatThrownBy(() -> service.updateInternational(s.getId(), null, next, intlCharge("1500"), List.of(), false))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("INV-12");
        service.updateInternational(s.getId(), null, next, intlCharge("1000"), List.of(), false);
        signedIn(Roles.COMPANY_ADMIN);
        service.updateInternational(s.getId(), null, next, intlCharge("1500"), List.of(), false);

        when(shipmentPaymentService.findForEdit(s.getId(), COMPANY))
                .thenReturn(Optional.of(new com.courier.modules.shipment.domain.ShipmentPayment()));
        assertThatThrownBy(() -> service.updateInternational(s.getId(), null, next, intlCharge("1700"), List.of(), false))
                .hasMessageContaining("Track page");

        s.setStatus(ShipmentStatus.MANIFEST_CREATED);
        assertThatThrownBy(() -> service.updateInternational(s.getId(), null, next, intlCharge("1500"), List.of(), false))
                .hasMessageContaining("only be edited while BOOKED");
        Shipment domestic = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(domestic.getId(), COMPANY)).thenReturn(Optional.of(domestic));
        assertThatThrownBy(() -> service.updateInternational(domestic.getId(), null, next, intlCharge("1500"), List.of(), false))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    private Shipment international() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.INTERNATIONAL);
        s.setShipmentNumber("AWB123");
        s.setIntlBillType("CASH");
        s.setIntlPayBy("CASH");
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(shipmentPaymentService.findForEdit(any(), any())).thenReturn(Optional.empty());
        return s;
    }

    private static Shipment internationalDetails(String bill, String payBy) {
        Shipment n = Shipment.builder().build();
        n.setBookingDate(LocalDate.of(2026, 12, 1));
        n.setIntlBillType(bill);
        n.setIntlPayBy(payBy);
        n.setSenderName("Ravi");
        n.setSenderAddress("12 MG Road");
        n.setSenderContact("9876543210");
        n.setPickupPincode("411001");
        n.setReceiverName("New Receiver");
        n.setReceiverAddress("1 High St");
        n.setReceiverContact("+44 20 7946 0000");
        n.setDeliveryPincode("SW1A 1AA");
        n.setKycNumber("ABCDE1234F");
        n.setActualWeight(new BigDecimal("2"));
        n.setVolumetricWeight(BigDecimal.ZERO);
        n.setChargeableWeight(new BigDecimal("2"));
        n.setNumberOfPackages(1);
        n.setDeclaredValue(new BigDecimal("500"));
        return n;
    }

    private static com.courier.modules.shipment.domain.ShipmentCharge intlCharge(String net) {
        var c = com.courier.modules.shipment.domain.ShipmentCharge.builder().build();
        c.setFreight(new BigDecimal(net));
        c.setNetAmount(new BigDecimal(net));
        return c;
    }

    @Test
    @DisplayName("edit form: switching Cash to Razorpay returns the wallet debit; a payment Razorpay received locks mode and method")
    void paymentMethodOnEdit() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, true);
        standingDebit(stored.getNetAmount());
        var payment = new com.courier.modules.shipment.domain.ShipmentPayment();
        payment.setMethod(com.courier.modules.shipment.domain.ShipmentPayment.Method.CASH);
        payment.setStatus(com.courier.modules.shipment.domain.ShipmentPayment.Status.PAID);
        when(shipmentPaymentService.findForEdit(s.getId(), COMPANY)).thenReturn(Optional.of(payment));

        service.update(s.getId(), withForm(editForm(null, null, null, null, null, com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY)));
        verify(walletService).refundBookingDebit(any());
        verify(walletService, never()).debitForBooking(any());
        verify(shipmentPaymentService).applyEdit(org.mockito.ArgumentMatchers.eq(s), org.mockito.ArgumentMatchers.eq(payment),
                org.mockito.ArgumentMatchers.eq(com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY), any(), any());

        payment.setMethod(com.courier.modules.shipment.domain.ShipmentPayment.Method.RAZORPAY);
        assertThatThrownBy(() -> service.update(s.getId(), withForm(editForm(null, null, null, null, null,
                com.courier.modules.shipment.domain.ShipmentPayment.Method.CASH))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Already paid by Razorpay");
    }

    @Test
    @DisplayName("edit form: Other Charges are sent without the Charges Master lines; not sending the lines keeps them")
    void chargeLinesStayOnEdit() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, false);
        when(bookingChargeLines.findForShipment(COMPANY, s.getId())).thenReturn(List.of(
                com.courier.modules.charge.domain.ShipmentBookingCharge.of(s.getId(),
                        com.courier.modules.charge.domain.BookingChargeCode.HANDLING, new BigDecimal("40.00"))));
        stored.setOtherCharges(new BigDecimal("65.00"));

        assertThat(service.editForm(s.getId()).typedOtherCharges()).isEqualByComparingTo("25");
        service.update(s.getId(), withForm(editForm(null, null, null, null, null, null), new BigDecimal("25")));

        assertThat(stored.getOtherCharges()).isEqualByComparingTo("65");
        verify(bookingChargeLines, never()).delete(any());
    }

    @Test
    @DisplayName("Edit opens the screen it was booked on; an older booking is worked out from what was booked")
    void editScreen() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        java.util.function.IntFunction<String> screen = rows ->
                com.courier.modules.shipment.domain.BookedVia.editScreen(s, rows, false, null).name();
        assertThat(screen.apply(1)).isEqualTo("CASH");
        s.setBusinessCustomerId(UUID.randomUUID());
        assertThat(screen.apply(1)).isEqualTo("CREDIT");
        s.setInvoiceValue(new BigDecimal("1000"));
        assertThat(screen.apply(1)).isEqualTo("BUSINESS_BOOKING");
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.QUICK);
        assertThat(screen.apply(1)).isEqualTo("QUICK");
        assertThat(screen.apply(2)).isEqualTo("CREDIT");
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.PORTAL);
        assertThat(screen.apply(1)).isEqualTo("CREDIT");
        // A customer added in an edit does not move the shipment to another screen.
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.CASH);
        assertThat(screen.apply(1)).isEqualTo("CASH");
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.SHIPMENT_BOOKING);
        assertThat(screen.apply(1)).isEqualTo("SHIPMENT_BOOKING");
        s.setBusinessCustomerId(null);
        assertThat(screen.apply(1)).isEqualTo("SHIPMENT_BOOKING");
        assertThat(service.create(command().bookedVia(com.courier.modules.shipment.domain.BookedVia.CASH)).getBookedVia())
                .isEqualTo(com.courier.modules.shipment.domain.BookedVia.CASH);
    }

    // ------------------------------------------------------------- admin POD

    @Test
    @DisplayName("an admin POD on an in-scanned shipment marks it DELIVERED to the receiver on the given date")
    void markDeliveredForPodFromInScan() {
        Shipment existing = existingShipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());
        LocalDate on = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusDays(2);

        Shipment delivered = service.markDeliveredForPod(existing.getId(), " Ramesh ", on, null);

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        var saved = org.mockito.ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(deliveryAssignmentRepository).save(saved.capture());
        assertThat(saved.getValue().getReceiverName()).isEqualTo("Ramesh");
        assertThat(saved.getValue().getDeliveredAt())
                .isEqualTo(on.atTime(12, 0).atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant());
        assertThat(saved.getValue().getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("an admin POD cannot mark a cancelled shipment delivered")
    void markDeliveredForPodRefusesCancelled() {
        Shipment existing = existingShipment(ShipmentStatus.CANCELLED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.markDeliveredForPod(existing.getId(), "Ramesh", null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("CANCELLED");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("removing the POD marks the photo and signature removed and leaves the shipment DELIVERED")
    void removePodMarksFilesRemoved() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        ShipmentAsset photo = ShipmentAsset.builder().shipmentId(existing.getId()).assetType(ShipmentAssetType.POD)
                .kind("PHOTO").assetUrl("https://store/p.jpg").build();
        ShipmentAsset booking = ShipmentAsset.builder().shipmentId(existing.getId()).assetType(ShipmentAssetType.BOOKING)
                .kind("PHOTO").assetUrl("https://store/b.jpg").build();
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(List.of(photo, booking));

        Shipment after = service.removePod(existing.getId(), "wrong parcel");

        assertThat(after.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(photo.getRemovedAt()).isNotNull();
        assertThat(booking.getRemovedAt()).isNull();
        verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_POD_REMOVED),
                any(), any(), org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>any());
    }

    @Test
    @DisplayName("removing the POD of a shipment that has none is refused")
    void removePodRefusedWhenNone() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(List.of());

        assertThatThrownBy(() -> service.removePod(existing.getId(), null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no POD");
    }

    // ------------------------------------------------------------- POD / proof attachments

    @Test
    @DisplayName("staff attach a POD file at any status (BOOKED) without changing the status")
    void addPodAttachmentAtAnyStatus() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompanyForUpdate(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(List.of());
        when(fileStoragePort.upload(any())).thenReturn(new FileStoragePort.StoredFile("https://store/a.pdf", "a.pdf"));
        when(shipmentAssetRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        ShipmentAsset saved = service.addPodAttachment(existing.getId(),
                new ShipmentService.AddPodAttachmentCommand(new byte[]{1}, "pod.PDF", "application/pdf", "pod"));

        assertThat(saved.getAssetType()).isEqualTo(ShipmentAssetType.POD);
        assertThat(saved.getKind()).isEqualTo("ATT_POD");
        assertThat(existing.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("a PROOF file is stored as ATT_PROOF and does not count as a delivery proof photo")
    void addProofAttachmentKind() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompanyForUpdate(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(fileStoragePort.upload(any())).thenReturn(new FileStoragePort.StoredFile("https://store/a.jpg", "a.jpg"));
        when(shipmentAssetRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        ShipmentAsset saved = service.addPodAttachment(existing.getId(),
                new ShipmentService.AddPodAttachmentCommand(new byte[]{1}, "id.jpg", "image/jpeg", "PROOF"));
        assertThat(saved.getKind()).isEqualTo("ATT_PROOF");

        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(List.of(saved));
        assertThat(service.proofPhotos(existing.getId())).isEmpty();
        assertThat(service.podAttachments(existing.getId())).containsExactly(saved);
    }

    @Test
    @DisplayName("an attachment of an unsupported type or kind is refused and nothing is stored")
    void addPodAttachmentRefusals() {
        Shipment existing = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompanyForUpdate(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.addPodAttachment(existing.getId(),
                new ShipmentService.AddPodAttachmentCommand(new byte[]{1}, "v.mp4", "video/mp4", "POD")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.addPodAttachment(existing.getId(),
                new ShipmentService.AddPodAttachmentCommand(new byte[]{1}, "a.jpg", "image/jpeg", "OTHER")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("POD or PROOF");
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("the 21st attachment is refused")
    void addPodAttachmentCap() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompanyForUpdate(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        List<ShipmentAsset> twenty = java.util.stream.IntStream.range(0, 20).mapToObj(i -> ShipmentAsset.builder()
                .shipmentId(existing.getId()).assetType(ShipmentAssetType.POD).kind("ATT_POD").assetUrl("u" + i).build()).toList();
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(twenty);
        assertThatThrownBy(() -> service.addPodAttachment(existing.getId(),
                new ShipmentService.AddPodAttachmentCommand(new byte[]{1}, "a.jpg", "image/jpeg", "POD")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Up to 20");
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("removing an attachment marks only that file removed and audits it")
    void removePodAttachmentMarksOne() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        ShipmentAsset a = ShipmentAsset.builder().shipmentId(existing.getId()).assetType(ShipmentAssetType.POD)
                .kind("ATT_POD").assetUrl("u1").build();
        a.setId(UUID.randomUUID());
        ShipmentAsset photo = ShipmentAsset.builder().shipmentId(existing.getId()).assetType(ShipmentAssetType.POD)
                .kind("PHOTO").assetUrl("u2").build();
        photo.setId(UUID.randomUUID());
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(List.of(a, photo));

        service.removePodAttachment(existing.getId(), a.getId(), "wrong file");

        assertThat(a.getRemovedAt()).isNotNull();
        assertThat(photo.getRemovedAt()).isNull();
        verify(auditService).record(org.mockito.ArgumentMatchers.eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_POD_REMOVED),
                any(), any(), org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>any());
        assertThatThrownBy(() -> service.removePodAttachment(existing.getId(), photo.getId(), null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------- uploadShipmentImage

    @Test
    @DisplayName("uploadShipmentImage refuses a file extension outside the accepted image set")
    void uploadShipmentImageRefusesUnacceptedExtension() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.uploadShipmentImage(existing.getId(),
                new ShipmentService.UploadShipmentImageCommand(new byte[]{1}, "photo.mp4", "video/mp4")))
                .isInstanceOf(BusinessRuleException.class);
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadShipmentImage stores the file and records it as a BOOKING asset")
    void uploadShipmentImageHappyPath() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(fileStoragePort.upload(any())).thenReturn(new FileStoragePort.StoredFile(
                "https://bucket.s3.amazonaws.com/shipment-photo/x.jpg", "shipment-photo/x.jpg"));

        String url = service.uploadShipmentImage(existing.getId(),
                new ShipmentService.UploadShipmentImageCommand(new byte[]{1, 2, 3}, "photo.JPG", "image/jpeg"));

        assertThat(url).isEqualTo("https://bucket.s3.amazonaws.com/shipment-photo/x.jpg");
        var captor = org.mockito.ArgumentCaptor.forClass(
                com.courier.modules.shipment.domain.ShipmentAsset.class);
        verify(shipmentAssetRepository).save(captor.capture());
        assertThat(captor.getValue().getAssetType())
                .isEqualTo(com.courier.modules.shipment.domain.ShipmentAssetType.BOOKING);
        assertThat(captor.getValue().getKind()).isEqualTo("PHOTO");
        assertThat(captor.getValue().getAssetUrl()).isEqualTo("https://bucket.s3.amazonaws.com/shipment-photo/x.jpg");
    }

    // ------------------------------------------------------------- proof photos (optional, up to 5 per attempt)

    private static ShipmentService.AddProofPhotoCommand proofCmd(Boolean locationAvailable, java.math.BigDecimal lat,
                                                                 java.math.BigDecimal lng, Integer accuracy) {
        return new ShipmentService.AddProofPhotoCommand(new byte[]{1, 2}, "proof.jpg", "image/jpeg",
                java.time.Instant.parse("2026-12-02T05:00:00Z"), lat, lng, accuracy, locationAvailable);
    }

    private static ShipmentService.AddProofPhotoCommand proofCmd() {
        return proofCmd(true, new java.math.BigDecimal("18.520430"), new java.math.BigDecimal("73.856744"), 12);
    }

    private static com.courier.modules.shipment.domain.ShipmentAsset proofAsset(Shipment s, java.time.Instant createdAt) {
        var a = com.courier.modules.shipment.domain.ShipmentAsset.builder().shipmentId(s.getId())
                .assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD).kind("PROOF")
                .assetUrl("https://bucket/proof-" + UUID.randomUUID() + ".jpg").build();
        a.setId(UUID.randomUUID());
        a.setCreatedAt(createdAt);
        return a;
    }

    /** Newest first, as the repository returns them. */
    private void assetsOnFile(Shipment s, com.courier.modules.shipment.domain.ShipmentAsset... assets) {
        when(shipmentAssetRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(assets));
    }

    private void storageReturns() {
        when(fileStoragePort.upload(any())).thenReturn(new FileStoragePort.StoredFile(
                "https://bucket.s3.amazonaws.com/pod/proof-1.jpg", "pod/proof-1.jpg"));
        when(shipmentAssetRepository.save(any())).thenAnswer(inv -> {
            var a = (com.courier.modules.shipment.domain.ShipmentAsset) inv.getArgument(0);
            a.setId(UUID.randomUUID());
            a.setCreatedAt(java.time.Instant.now());
            return a;
        });
    }

    @Test
    @DisplayName("proofPhotoStoredWithCaptureFields")
    void proofPhotoStoredWithCaptureFields() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        storageReturns();

        var result = service.addProofPhoto(s.getId(), proofCmd());

        var captor = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentAsset.class);
        verify(shipmentAssetRepository).save(captor.capture());
        var saved = captor.getValue();
        assertThat(saved.getKind()).isEqualTo("PROOF");
        assertThat(saved.getAssetType()).isEqualTo(com.courier.modules.shipment.domain.ShipmentAssetType.POD);
        assertThat(saved.getAssetUrl()).isEqualTo("https://bucket.s3.amazonaws.com/pod/proof-1.jpg");
        assertThat(saved.getCapturedAt()).isEqualTo(java.time.Instant.parse("2026-12-02T05:00:00Z"));
        assertThat(saved.getLatitude()).isEqualByComparingTo("18.520430");
        assertThat(saved.getLongitude()).isEqualByComparingTo("73.856744");
        assertThat(saved.getAccuracyM()).isEqualTo(12);
        assertThat(saved.getLocationAvailable()).isTrue();
        assertThat(result).containsExactly(saved);
    }

    @Test
    @DisplayName("proofForOthersShipment404")
    void proofForOthersShipment404() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, RIDER);

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(fileStoragePort, never()).upload(any());
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("proofWhenNotOutForDelivery")
    void proofWhenNotOutForDelivery() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.IN_SCAN);
        outForDelivery(s, CALLER);

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(BusinessRuleException.class);
        verify(fileStoragePort, never()).upload(any());
        verify(shipmentAssetRepository, never()).save(any());
    }

    private com.courier.modules.shipment.domain.DeliveryAssignment deliveredBy(Shipment s, UUID user, java.time.Duration ago) {
        var a = outForDelivery(s, user);
        a.setStatus(com.courier.modules.shipment.domain.DeliveryAssignmentStatus.DELIVERED);
        a.setDeliveredAt(java.time.Instant.now().minus(ago));
        return a;
    }

    @Test
    @DisplayName("proofAfterOwnRecentDelivery: a proof photo is added to the rider's own delivery of the last 7 days")
    void proofAfterOwnRecentDelivery() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        var a = deliveredBy(s, CALLER, java.time.Duration.ofDays(1));
        assetsOnFile(s, proofAsset(s, a.getAssignedAt().plusSeconds(60)));
        storageReturns();

        var result = service.addProofPhoto(s.getId(), proofCmd());

        assertThat(result).hasSize(2);
        assertThat(result.get(1).getKind()).isEqualTo("PROOF");
        verify(shipmentAssetRepository).save(any());
    }

    @Test
    @DisplayName("proofAfterOldDeliveryRefused: older than 7 days is refused, nothing stored")
    void proofAfterOldDeliveryRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        deliveredBy(s, CALLER, java.time.Duration.ofDays(8));

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Proof photos after delivery are only for your own deliveries of the last 7 days.");
        verify(fileStoragePort, never()).upload(any());
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("proofAfterSomeoneElsesDeliveryRefused: a staff member who did not deliver it is refused")
    void proofAfterSomeoneElsesDeliveryRefused() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        deliveredBy(s, RIDER, java.time.Duration.ofDays(1));

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(BusinessRuleException.class);
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("sixthProofAfterDeliveryRefused: the 5-photo cap covers photos taken during and after delivery")
    void sixthProofAfterDeliveryRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        var a = deliveredBy(s, CALLER, java.time.Duration.ofDays(1));
        java.time.Instant after = a.getAssignedAt().plusSeconds(60);
        assetsOnFile(s, proofAsset(s, after.plusSeconds(4)), proofAsset(s, after.plusSeconds(3)),
                proofAsset(s, after.plusSeconds(2)), proofAsset(s, after.plusSeconds(1)), proofAsset(s, after));

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Up to 5 proof photos per delivery.");
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("sixthProofRefused")
    void sixthProofRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        java.time.Instant after = a.getAssignedAt().plusSeconds(60);
        assetsOnFile(s, proofAsset(s, after.plusSeconds(4)), proofAsset(s, after.plusSeconds(3)),
                proofAsset(s, after.plusSeconds(2)), proofAsset(s, after.plusSeconds(1)), proofAsset(s, after));
        storageReturns();

        assertThatThrownBy(() -> service.addProofPhoto(s.getId(), proofCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessage("Up to 5 proof photos per delivery.");
        verify(fileStoragePort, never()).upload(any());
        verify(shipmentAssetRepository, never()).save(any());
    }

    @Test
    @DisplayName("countResetsAfterRedispatch: proofs from before the current dispatch do not count")
    void countResetsAfterRedispatch() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        java.time.Instant old = a.getAssignedAt().minusSeconds(600);
        assetsOnFile(s, proofAsset(s, old.plusSeconds(4)), proofAsset(s, old.plusSeconds(3)),
                proofAsset(s, old.plusSeconds(2)), proofAsset(s, old.plusSeconds(1)), proofAsset(s, old));
        storageReturns();

        var result = service.addProofPhoto(s.getId(), proofCmd());

        assertThat(result).hasSize(1);
        verify(shipmentAssetRepository).save(any());
    }

    @Test
    @DisplayName("noLocationStoresNullCoords")
    void noLocationStoresNullCoords() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        storageReturns();

        service.addProofPhoto(s.getId(), proofCmd(false, new java.math.BigDecimal("18.5"), new java.math.BigDecimal("73.8"), 30));

        var captor = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentAsset.class);
        verify(shipmentAssetRepository).save(captor.capture());
        assertThat(captor.getValue().getLocationAvailable()).isFalse();
        assertThat(captor.getValue().getLatitude()).isNull();
        assertThat(captor.getValue().getLongitude()).isNull();
        assertThat(captor.getValue().getAccuracyM()).isNull();
        assertThat(captor.getValue().getCapturedAt()).isNotNull();
    }

    @Test
    @DisplayName("proofPhotosDoNotSatisfyPod: only PROOF assets and no verification still gets the POD refusal")
    void proofPhotosDoNotSatisfyPod() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        assetsOnFile(s, proofAsset(s, a.getAssignedAt().plusSeconds(60)));

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Upload the POD photo from the app before marking SHP2607300000001 delivered.");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    private static com.courier.modules.shipment.domain.ShipmentAsset proofAt(Shipment s, java.time.Instant createdAt,
                                                                             java.time.Instant capturedAt) {
        var a = proofAsset(s, createdAt);
        a.setCapturedAt(capturedAt);
        return a;
    }

    @Test
    @DisplayName("currentAttemptFlagSet: false before the re-dispatch, true after")
    void currentAttemptFlagSet() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        var before = proofAsset(s, a.getAssignedAt().minusSeconds(60));
        var after = proofAsset(s, a.getAssignedAt().plusSeconds(60));
        assetsOnFile(s, after, before);

        assertThat(service.currentAttemptProofIds(s.getId())).containsExactly(after.getId());
    }

    @Test
    @DisplayName("duplicateCapturedAtNotStoredTwice")
    void duplicateCapturedAtNotStoredTwice() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        storageReturns();

        var first = service.addProofPhoto(s.getId(), proofCmd());
        assertThat(first).hasSize(1);
        // the stored row now exists, with sub-millisecond noise the DB would keep (DATETIME(6))
        var stored = first.get(0);
        stored.setCapturedAt(java.time.Instant.parse("2026-12-02T05:00:00.000123Z"));
        stored.setCreatedAt(a.getAssignedAt().plusSeconds(10));
        assetsOnFile(s, stored);

        var second = service.addProofPhoto(s.getId(), proofCmd());

        assertThat(second).containsExactly(stored);
        verify(shipmentAssetRepository, org.mockito.Mockito.times(1)).save(any());
        verify(fileStoragePort, org.mockito.Mockito.times(1)).upload(any());
    }

    @Test
    @DisplayName("duplicateAtCapNotRefused")
    void duplicateAtCapNotRefused() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        java.time.Instant cap = java.time.Instant.parse("2026-12-02T05:00:00Z");
        java.time.Instant after = a.getAssignedAt().plusSeconds(60);
        assetsOnFile(s, proofAt(s, after.plusSeconds(4), cap), proofAt(s, after.plusSeconds(3), cap.minusSeconds(1)),
                proofAt(s, after.plusSeconds(2), cap.minusSeconds(2)), proofAt(s, after.plusSeconds(1), cap.minusSeconds(3)),
                proofAt(s, after, cap.minusSeconds(4)));
        storageReturns();

        assertThat(service.addProofPhoto(s.getId(), proofCmd())).hasSize(5);
        verify(shipmentAssetRepository, never()).save(any());
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("proofUploadLocksShipmentBeforeCheckingAndStoring")
    void proofUploadLocksShipmentBeforeCheckingAndStoring() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        storageReturns();

        service.addProofPhoto(s.getId(), proofCmd());

        var order = org.mockito.Mockito.inOrder(shipmentRepository, deliveryAssignmentRepository,
                shipmentAssetRepository, fileStoragePort);
        order.verify(shipmentRepository).findByIdWithinCompanyForUpdate(s.getId(), COMPANY);
        order.verify(deliveryAssignmentRepository, org.mockito.Mockito.atLeastOnce()).findByShipmentIdWithinCompany(s.getId(), COMPANY);
        order.verify(shipmentAssetRepository).findAllByShipmentIdWithinCompany(s.getId(), COMPANY);
        order.verify(fileStoragePort).upload(any());
        order.verify(shipmentAssetRepository).save(any());
    }

    @Test
    @DisplayName("duplicateCapturedAtFromEarlierAttemptStillStored: the dedupe is per attempt")
    void duplicateCapturedAtFromEarlierAttemptStillStored() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        var a = outForDelivery(s, CALLER);
        assetsOnFile(s, proofAt(s, a.getAssignedAt().minusSeconds(60), java.time.Instant.parse("2026-12-02T05:00:00Z")));
        storageReturns();

        assertThat(service.addProofPhoto(s.getId(), proofCmd())).hasSize(1);
        verify(shipmentAssetRepository).save(any());
    }

    @Test
    @DisplayName("proofPhotosListNewestFirstOwnOnly: PROOF only, newest first; another rider's shipment is a 404")
    void proofPhotosListNewestFirstOwnOnly() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment mine = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(mine, CALLER);
        java.time.Instant t = java.time.Instant.now();
        var newest = proofAsset(mine, t);
        var older = proofAsset(mine, t.minusSeconds(60));
        var pod = com.courier.modules.shipment.domain.ShipmentAsset.builder().shipmentId(mine.getId())
                .assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD).kind("PHOTO").assetUrl("https://pod/p.jpg").build();
        assetsOnFile(mine, newest, pod, older);

        assertThat(service.proofPhotos(mine.getId())).containsExactly(newest, older);

        Shipment theirs = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(theirs, RIDER);
        assertThatThrownBy(() -> service.proofPhotos(theirs.getId()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    // ------------------------------------------- created roles: own branch only (Task 8)

    private static final UUID OTHER_BRANCH = UUID.randomUUID();

    private Shipment stubbedShipment(ShipmentStatus status) {
        Shipment s = existingShipment(status);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        org.mockito.Mockito.lenient().when(shipmentRepository.findByIdWithinCompanyForUpdate(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        org.mockito.Mockito.lenient().when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, s.getTrackingNumber())).thenReturn(Optional.empty());
        org.mockito.Mockito.lenient().when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, s.getTrackingNumber())).thenReturn(Optional.of(s));
        return s;
    }

    /** Runs the search spec against mocks and returns the criteria builder, to see whether it matched nothing. */
    @SuppressWarnings("unchecked")
    private jakarta.persistence.criteria.CriteriaBuilder searchPredicateBuilder() {
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        ShipmentCriteria c = new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        service.search(c, org.springframework.data.domain.Pageable.unpaged());
        org.mockito.ArgumentCaptor<org.springframework.data.jpa.domain.Specification<Shipment>> spec =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.jpa.domain.Specification.class);
        verify(shipmentRepository).findAll(spec.capture(), any(org.springframework.data.domain.Pageable.class));
        jakarta.persistence.criteria.Root<Shipment> root = org.mockito.Mockito.mock(jakarta.persistence.criteria.Root.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        jakarta.persistence.criteria.CriteriaQuery<?> query = org.mockito.Mockito.mock(jakarta.persistence.criteria.CriteriaQuery.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        jakarta.persistence.criteria.CriteriaBuilder cb = org.mockito.Mockito.mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        spec.getValue().toPredicate(root, query, cb);
        return cb;
    }

    @Test
    @DisplayName("createdRoleWithoutBranchSearchMatchesNothing: no own branch is never company-wide (Review Focus 1)")
    void createdRoleWithoutBranchSearchMatchesNothing() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());

        jakarta.persistence.criteria.CriteriaBuilder cb = searchPredicateBuilder();

        verify(cb).disjunction();
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchSearchIsUnchanged: still company-wide, as before")
    void builtInBranchManagerWithoutBranchSearchIsUnchanged() {
        signedIn(Roles.BRANCH_MANAGER);
        when(userService.getById(CALLER)).thenReturn(new com.courier.modules.company.domain.User());

        jakarta.persistence.criteria.CriteriaBuilder cb = searchPredicateBuilder();

        verify(cb, never()).disjunction();
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleCannotReadAnotherBranchShipment: by number and by id, booked and delivered elsewhere (Review Focus 2)")
    void createdRoleCannotReadAnotherBranchShipment() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        Shipment s = stubbedShipment(ShipmentStatus.BOOKED);

        Class<com.courier.shared.exception.ResourceNotFoundException> notFound =
                com.courier.shared.exception.ResourceNotFoundException.class;
        assertThatThrownBy(() -> service.getByTrackingNumber(s.getTrackingNumber())).isInstanceOf(notFound)
                .hasMessageContaining(s.getTrackingNumber());
        assertThatThrownBy(() -> service.getById(s.getId())).isInstanceOf(notFound);
    }

    @Test
    @DisplayName("createdRoleReadsAShipmentTouchingTheirBranch: delivery, current or next stop counts")
    void createdRoleReadsAShipmentTouchingTheirBranch() {
        signedIn("JYOTI_ROLE");
        Shipment s = stubbedShipment(ShipmentStatus.DISPATCHED);
        s.setNextLocationId(CROSSING_BRANCH);

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        assertThat(service.getById(s.getId())).isSameAs(s);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(CROSSING_BRANCH));
        assertThat(service.getByTrackingNumber(s.getTrackingNumber())).isSameAs(s);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(s.getId()))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchReadsAsBefore: no own-branch check for built-in roles")
    void builtInBranchManagerWithoutBranchReadsAsBefore() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = stubbedShipment(ShipmentStatus.BOOKED);

        assertThat(service.getById(s.getId())).isSameAs(s);
        assertThat(service.getByTrackingNumber(s.getTrackingNumber())).isSameAs(s);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleInScanAtAnotherBranchIsNotFound: the receiving branch must be their own")
    void createdRoleInScanAtAnotherBranchIsNotFound() {
        signedIn("JYOTI_ROLE");
        Shipment s = stubbedShipment(ShipmentStatus.DISPATCHED);

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        assertThatThrownBy(() -> service.inScan(DELIVERY_BRANCH, List.of(s.getTrackingNumber()), null, null, null, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.inScan(DELIVERY_BRANCH, List.of(s.getTrackingNumber()), null, null, null, null))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("builtInInScanIsUnchanged: a branch manager without a branch is not held to one")
    void builtInInScanIsUnchanged() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = stubbedShipment(ShipmentStatus.DELIVERED);

        var result = service.inScan(DELIVERY_BRANCH, List.of(s.getTrackingNumber()), null, null, null, null);

        assertThat(result.results()).hasSize(1);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleCannotActOnAnotherBranchShipment: every write 404s before it changes anything")
    void createdRoleCannotActOnAnotherBranchShipment() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).manualStatusOverrideEnabled(true).build());
        Shipment out = stubbedShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(out, RIDER);
        Shipment booked = stubbedShipment(ShipmentStatus.BOOKED);
        Shipment rto = stubbedShipment(ShipmentStatus.IN_SCAN);
        rto.setRto(true);
        rto.setCurrentLocationId(BOOKING_BRANCH);

        Class<com.courier.shared.exception.ResourceNotFoundException> notFound =
                com.courier.shared.exception.ResourceNotFoundException.class;
        assertThatThrownBy(() -> service.deliver(out.getId(), deliverCmd())).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.markUndelivered(out.getId(),
                com.courier.modules.shipment.domain.UndeliveredReason.REFUSED, null)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.uploadPodFile(out.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "p.jpg", "image/jpeg", "PHOTO"))).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.cancel(booked.getId(), "changed my mind")).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.uploadShipmentImage(booked.getId(),
                new ShipmentService.UploadShipmentImageCommand(new byte[]{1}, "p.jpg", "image/jpeg"))).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.returnToSender(booked.getId(), "refused")).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.handBackToSender(rto.getId(), "Asha", null, null)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.overrideStatus(booked.getId(), new ShipmentService.OverrideStatusCommand(
                ShipmentStatus.READY_FOR_MANIFEST, "fix", null, null, null, null, null, null, null, null))).isInstanceOf(notFound);

        assertThat(out.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(booked.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(rto.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        verify(shipmentRepository, never()).save(any());
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("createdRoleCancelsTheirOwnBranchShipment: the check lets their own work through")
    void createdRoleCancelsTheirOwnBranchShipment() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        Shipment booked = stubbedShipment(ShipmentStatus.BOOKED);

        assertThat(service.cancel(booked.getId(), "changed my mind").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    @DisplayName("createdRoleDrsAndDateChangeSkipAnotherBranchShipment: the row reads as not found")
    void createdRoleDrsAndDateChangeSkipAnotherBranchShipment() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        UUID boy = UUID.randomUUID();
        when(userLookup.contactVisibleTo(boy, CALLER, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.UserLookupPort.Contact(boy, "Sanju Boy", "9876543210")));
        Shipment s = stubbedShipment(ShipmentStatus.IN_SCAN);

        var drs = service.assignOutForDelivery(List.of(s.getId()), boy, null, null, null);
        var dates = service.changeBookingDate(List.of(s.getId()), LocalDate.of(2026, 7, 29));

        assertThat(drs.results()).singleElement().satisfies(o -> assertThat(o.success()).isFalse());
        assertThat(dates).singleElement().satisfies(d -> assertThat(d.message()).isEqualTo("Shipment not found."));
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("createdRoleDateChangeLooksUpBranchOnce: several shipments, one branch lookup")
    void createdRoleDateChangeLooksUpBranchOnce() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        Shipment a = stubbedShipment(ShipmentStatus.BOOKED);
        Shipment b = stubbedShipment(ShipmentStatus.BOOKED);

        var dates = service.changeBookingDate(List.of(a.getId(), b.getId()), LocalDate.of(2026, 7, 29));

        assertThat(dates).hasSize(2).allSatisfy(d -> assertThat(d.message()).isEqualTo("Shipment not found."));
        verify(userLookup, org.mockito.Mockito.times(1)).branchOf(CALLER, COMPANY);
    }

    @Test
    @DisplayName("createdRoleWithoutBranchCannotUploadAnInScanPhoto")
    void createdRoleWithoutBranchCannotUploadAnInScanPhoto() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.uploadInScanPhoto(
                new ShipmentService.UploadInScanPhotoCommand(new byte[]{1}, "p.jpg", "image/jpeg")))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("createdRoleWithoutBranchQueuesAreEmpty: undelivered and returns are never company-wide")
    void createdRoleWithoutBranchQueuesAreEmpty() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        Shipment any = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findOpenUndelivered(COMPANY)).thenReturn(List.of(any));
        when(shipmentRepository.findOpenReturns(COMPANY)).thenReturn(List.of(any));

        assertThat(service.openUndelivered()).isEmpty();
        assertThat(service.openReturns()).isEmpty();
    }

    @Test
    @DisplayName("createdRoleCannotReadAnotherBranchShipmentDetails: every per-shipment read 404s")
    void createdRoleCannotReadAnotherBranchShipmentDetails() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        Shipment s = stubbedShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        UUID id = s.getId();

        Class<com.courier.shared.exception.ResourceNotFoundException> notFound =
                com.courier.shared.exception.ResourceNotFoundException.class;
        assertThatThrownBy(() -> service.getHistory(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getCharges(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.timeline(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getItems(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getDocuments(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getAssets(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getEwayBill(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.getDeliveryAssignment(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.proofPhotos(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.currentAttemptProofIds(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.podAttachments(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.requireOwnDelivery(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.attachPodAsset(id, "PHOTO", "https://x/p.jpg")).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.markPodApproved(id)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.markDeliveredForPod(id, "Rahul", null, null)).isInstanceOf(notFound);
        assertThatThrownBy(() -> service.recordDeliveryChoice(id,
                com.courier.modules.shipment.domain.DeliveryChoice.values()[0], null, null, null)).isInstanceOf(notFound);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchReadsDetailsAsBefore: no own-branch check")
    void builtInBranchManagerWithoutBranchReadsDetailsAsBefore() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = stubbedShipment(ShipmentStatus.OUT_FOR_DELIVERY);

        assertThat(service.getHistory(s.getId())).isEmpty();
        assertThat(service.getItems(s.getId())).isEmpty();
        assertThat(service.timeline(s.getId())).isNotEmpty();
        service.requireOwnDelivery(s.getId());
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("createdRoleBulkTrackHidesOtherBranchShipments: a foreign number reads as unknown")
    void createdRoleBulkTrackHidesOtherBranchShipments() {
        signedIn("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY_BRANCH));
        Shipment mine = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment theirs = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        theirs.setId(UUID.randomUUID());
        theirs.setBookingBranchId(OTHER_BRANCH);
        theirs.setDeliveryBranchId(CROSSING_BRANCH);
        when(shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(COMPANY, List.of("A", "B")))
                .thenReturn(List.of(mine, theirs));

        assertThat(service.bulkTrack(List.of("A", "B"))).containsExactly(mine);
        verify(userLookup, org.mockito.Mockito.times(1)).branchOf(CALLER, COMPANY); // once, not per row
    }

    @Test
    @DisplayName("bulk track also finds shipments by forwarder number, once each")
    void bulkTrackByForwarderNumber() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment byAwb = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment byForwarder = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        byForwarder.setId(UUID.randomUUID());
        when(shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(COMPANY, List.of("A", "F")))
                .thenReturn(List.of(byAwb));
        when(shipmentRepository.findAllByCompanyIdAndForwarderNumberIn(COMPANY, List.of("A", "F")))
                .thenReturn(List.of(byForwarder, byAwb));

        assertThat(service.bulkTrack(List.of("A", "F"))).containsExactly(byAwb, byForwarder);
    }

    @Test
    @DisplayName("track finds a shipment by its forwarder number when no AWB or shipment number matches")
    void trackByForwarderNumber() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "1737738525")).thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "1737738525")).thenReturn(Optional.empty());
        when(shipmentRepository.findAllByCompanyIdAndForwarderNumberIn(COMPANY, List.of("1737738525"))).thenReturn(List.of(s));

        assertThat(service.getByTrackingNumber(" 1737738525 ")).isSameAs(s);
    }

    @Test
    @DisplayName("a forwarder number shared by two shipments is not guessed")
    void sharedForwarderNumberNotFound() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment a = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment b = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        b.setId(UUID.randomUUID());
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "F1")).thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, "F1")).thenReturn(Optional.empty());
        when(shipmentRepository.findAllByCompanyIdAndForwarderNumberIn(COMPANY, List.of("F1"))).thenReturn(List.of(a, b));

        assertThatThrownBy(() -> service.getByTrackingNumber("F1"))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("builtInBulkTrackIsUnchanged")
    void builtInBulkTrackIsUnchanged() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment mine = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment theirs = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        theirs.setBookingBranchId(OTHER_BRANCH);
        when(shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(COMPANY, List.of("A", "B")))
                .thenReturn(List.of(mine, theirs));

        assertThat(service.bulkTrack(List.of("A", "B"))).containsExactly(mine, theirs);
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("builtInBranchManagerWithoutBranchQueuesAreUnchanged: still read through UserService, still empty")
    void builtInBranchManagerWithoutBranchQueuesAreUnchanged() {
        signedIn(Roles.BRANCH_MANAGER);
        when(userService.getById(CALLER)).thenReturn(new com.courier.modules.company.domain.User());
        Shipment any = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findOpenUndelivered(COMPANY)).thenReturn(List.of(any));
        when(shipmentRepository.findOpenReturns(COMPANY)).thenReturn(List.of(any));

        assertThat(service.openUndelivered()).isEmpty();
        assertThat(service.openReturns()).isEmpty();
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("a booking operator edits only shipments that touch their own branch; any other is not found")
    void bookingDeskEditsOwnBranchOnly() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, true);
        signedIn("BOOKING_OPERATOR");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        LocalDate day = LocalDate.of(2026, 8, 2);

        assertThatThrownBy(() -> service.update(s.getId(), updateCommand(0L))).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.editForm(s.getId())).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.addDocument(s.getId(), null)).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.uploadShipmentImage(s.getId(), null)).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThat(service.changeBookingDate(List.of(s.getId()), day)).singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo("REFUSED"));

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING_BRANCH));
        assertThat(service.changeBookingDate(List.of(s.getId()), day)).singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo("CHANGED"));
        assertThat(service.update(s.getId(), updateCommand(0L)).getReceiverName()).isEqualTo("Rahul Verma (updated)");
    }

    @Test
    @DisplayName("customer service: held to their branch when they have one, company-wide from head office, like their search")
    void customerServiceEditScope() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, true);
        signedIn("CUSTOMER_SERVICE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        assertThatThrownBy(() -> service.setDescription(s.getId(), "Books")).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.editForm(s.getId())).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);

        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThat(service.update(s.getId(), updateCommand(0L)).getReceiverName()).isEqualTo("Rahul Verma (updated)");
    }

    @Test
    @DisplayName("a created role with SHIPMENT_UPDATE edits only its own branch's shipments; with no branch, none")
    void createdRoleEditScope() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        editable(s, true);
        signedIn("CRM");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.editForm(s.getId())).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER_BRANCH));
        assertThatThrownBy(() -> service.editForm(s.getId())).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("head-office customer service searches the whole company without the Users right")
    void headOfficeCustomerServiceSearches() {
        signedIn("CUSTOMER_SERVICE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        when(userService.getById(CALLER)).thenThrow(new com.courier.shared.exception.ResourceNotFoundException("User", CALLER));
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        assertThat(service.search(null, org.springframework.data.domain.Pageable.unpaged())).isEmpty();
        verify(shipmentRepository).findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any(),
                any(org.springframework.data.domain.Pageable.class));
    }

    // ---------------------------------------------------------------- helpers

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "admin@legacy.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static CreateShipmentCommand msrtcCommand(java.util.UUID deliveryBranchId, boolean crossing) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, crossing,
                crossing ? List.of(java.util.UUID.randomUUID()) : null, null, null, null, null, null,
                null, null, null, null, null, null, null,
                com.courier.modules.shipment.domain.FlowType.MSRTC, deliveryBranchId);
    }

    @Test
    @DisplayName("an MSRTC booking is written straight to its delivery branch, as MSRTC")
    void msrtcBookingCarriesDeliveryBranch() {
        java.util.UUID to = java.util.UUID.randomUUID();
        when(branchLookup.findBranch(to, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(to, "SAT", "Satara", true)));

        Shipment created = service.create(msrtcCommand(to, false));

        assertThat(created.getFlowType()).isEqualTo(com.courier.modules.shipment.domain.FlowType.MSRTC);
        assertThat(created.getDeliveryBranchId()).isEqualTo(to);
        assertThat(created.getNextLocationId()).isEqualTo(to);
    }

    @Test
    @DisplayName("an MSRTC booking is refused without a delivery branch, to itself, to an unknown "
            + "branch, or with crossing")
    void msrtcBookingRules() {
        java.util.UUID unknown = java.util.UUID.randomUUID();
        when(branchLookup.findBranch(unknown, COMPANY)).thenReturn(java.util.Optional.empty());

        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(null, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(BOOKING_BRANCH, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(unknown, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(java.util.UUID.randomUUID(), true)));
    }

    // ---------------------------------------------------------------- partner carrier (V304)

    private static final java.util.UUID CARRIER_QUOTE = java.util.UUID.randomUUID();

    private static CreateShipmentCommand forCarrier(CreateShipmentCommand c) {
        try {
            var parts = CreateShipmentCommand.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            Class<?>[] types = new Class<?>[parts.length];
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                values[i] = parts[i].getName().equals("carrierQuoteId") ? CARRIER_QUOTE : parts[i].getAccessor().invoke(c);
            }
            return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private com.courier.modules.shipment.domain.PartnerCarrierPort carrierPriced(String freight) {
        var port = mock(com.courier.modules.shipment.domain.PartnerCarrierPort.class);
        when(port.require(eq(CARRIER_QUOTE), any())).thenReturn(new com.courier.modules.shipment.domain.PartnerCarrierPort.Carrier(
                CARRIER_QUOTE, "DELHIVERY", "Delhivery", "SURFACE", "Delhivery Surface", 7, new BigDecimal(freight), "Port Blair"));
        service.setPartnerCarriers(port);
        return port;
    }

    @Test
    @DisplayName("booked for a partner carrier: its quoted freight, its delivery time and our own number; the demand is still logged")
    void booksForPartnerCarrier() {
        var port = carrierPriced("220.00");
        var demand = mock(com.courier.modules.master.application.PincodeDemandLog.class);
        service.setPincodeDemand(demand);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("100000.00"));
        when(walletService.getForBranch(any())).thenReturn(wallet);

        Shipment created = service.create(forCarrier(command()));

        verify(freightCalculationService, never()).calculate(any(), any(), any(), any(), any(), any(), any());
        assertThat(created.getCarrierServiceName()).isEqualTo("Delhivery Surface");
        assertThat(created.getForwardState()).isNull();     // the hub hands it over later
        assertThat(created.getShipmentNumber()).isEqualTo(thisMonth() + "0001");
        assertThat(created.getToCity()).isEqualTo("Port Blair");
        assertThat(created.getExpectedDeliveryDate()).isEqualTo(created.getBookingDate().plusDays(7));
        assertThat(created.keepsPrice()).isTrue();
        var charge = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("220.00");
        verify(port).booked(CARRIER_QUOTE);
        verify(demand).missed(eq(DELIVERY_PINCODE), any(), any(), any(), eq(BOOKING_BRANCH));
        var asked = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.PartnerCarrierPort.Booking.class);
        verify(port).require(eq(CARRIER_QUOTE), asked.capture());
        assertThat(asked.getValue().weightKg()).isEqualByComparingTo("5.000");
    }

    @Test
    @DisplayName("a To Pay booking cannot be made for a partner carrier")
    void noToPayForPartnerCarrier() {
        carrierPriced("220.00");
        PaymentMode toPay = new PaymentMode();
        toPay.setCollectAtDelivery(true);
        when(paymentModeService.getById(any())).thenReturn(toPay);

        assertThatThrownBy(() -> service.create(forCarrier(command()))).hasMessageContaining("To Pay is not possible");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("an edit of a partner carrier booking keeps its price, and may not change the PIN code or the parcels")
    void editKeepsCarrierPrice() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        var stored = editable(s, true);
        stored.setNetAmount(new BigDecimal("260.00"));
        s.setCarrierProvider("DELHIVERY");
        s.setCarrierServiceName("Delhivery Surface");
        org.mockito.Mockito.clearInvocations(freightCalculationService);

        service.update(s.getId(), updateCommand(0L));       // same PIN code and weight as the first edit left

        assertThat(stored.getNetAmount()).isEqualByComparingTo("260.00");
        verify(freightCalculationService, never()).calculate(any(), any(), any(), any(), any(), any(), any());

        s.setDeliveryPincode("744101");
        assertThatThrownBy(() -> service.update(s.getId(), updateCommand(0L))).hasMessageContaining("booked with Delhivery Surface at its price");
        assertThat(ShipmentEditRules.locks(s, new ShipmentEditRules.Facts(true, null, null, false, java.util.Set.of())))
                .containsKeys(ShipmentEditRules.PAYMENT_MODE, ShipmentEditRules.FINAL_AMOUNT, ShipmentEditRules.CLIENT);
    }

    private static CreateShipmentCommand command() {
        return command("Asha Shah", "221B Baker Street, Pune", "9876543210");
    }

    private static CreateShipmentCommand command(String senderName, String senderAddress, String senderContact) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                senderName, senderAddress, senderContact,
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand commandWithOdaOverride(BigDecimal odaCharge) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care",
                null, odaCharge, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand commandWithRatePerKgOverride(BigDecimal ratePerKgOverride) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care",
                null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, ratePerKgOverride,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand commandWithManualNumber(String manualShipmentNumber) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, manualShipmentNumber, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static UpdateShipmentCommand updateCommand(Long expectedVersion) {
        return new UpdateShipmentCommand(
                expectedVersion, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma (updated)", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "updated", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand command(String senderName, String senderAddress, String senderContact,
                                                   boolean crossing, java.util.UUID crossingBranchId) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                senderName, senderAddress, senderContact,
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, crossing,
                crossingBranchId == null ? null : List.of(crossingBranchId), null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    // ---- installation at delivery (V218) ---------------------------------------------------------------------------

    private Shipment installationShipment(ShipmentStatus status, int packages) {
        Shipment s = existingShipment(status);
        s.setInstallationRequired(true);
        s.setNumberOfPackages(packages);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    private com.courier.modules.shipment.domain.ShipmentCharge chargeOf(Shipment s) {
        var c = com.courier.modules.shipment.domain.ShipmentCharge.builder().shipmentId(s.getId())
                .freight(new BigDecimal("375.00")).otherCharges(BigDecimal.ZERO).gstAmount(new BigDecimal("67.50"))
                .netAmount(new BigDecimal("442.50")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(c));
        return c;
    }

    private void installationRate(String perPackage) {
        var rate = com.courier.modules.charge.domain.BookingChargeRate.of(null, com.courier.modules.charge.domain.BookingChargeCode.INSTALLATION);
        rate.set(com.courier.modules.charge.domain.BookingChargeCalc.PER_PIECE, new BigDecimal(perPackage), null, true);
        when(bookingChargeRates.findCompanyRates(any())).thenReturn(List.of(rate));
    }

    @Test
    @DisplayName("installed: the Charges Master's Installation Charges (per package) plus GST go on the shipment and are announced")
    void installedAddsTheInstallationCharge() {
        Shipment s = installationShipment(ShipmentStatus.DELIVERED, 3);
        var charge = chargeOf(s);
        installationRate("200");
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .gstPercentage(new BigDecimal("18")).toPayCharge(BigDecimal.ZERO).build());

        Shipment done = service.recordInstallation(s.getId(), true);

        assertThat(done.getInstallationStatus()).isEqualTo(com.courier.modules.shipment.domain.InstallationStatus.INSTALLED);
        assertThat(done.getInstallationCharge()).isEqualByComparingTo("600");
        assertThat(charge.getOtherCharges()).isEqualByComparingTo("600");
        assertThat(charge.getGstAmount()).isEqualByComparingTo("175.50");
        assertThat(charge.getNetAmount()).isEqualByComparingTo("1150.50");
        verify(bookingChargeLines).save(any());
        org.mockito.ArgumentCaptor<Object> events = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).anySatisfy(e -> {
            assertThat(e).isInstanceOf(com.courier.modules.shipment.application.event.ShipmentEvent.InstallationCharged.class);
            assertThat(((com.courier.modules.shipment.application.event.ShipmentEvent.InstallationCharged) e).amount())
                    .isEqualByComparingTo("708.00");
        });
    }

    @Test
    @DisplayName("not installed: recorded with no charge; it cannot be recorded twice")
    void notInstalledIsRecordedOnce() {
        Shipment s = installationShipment(ShipmentStatus.DELIVERED, 1);
        var charge = chargeOf(s);

        Shipment done = service.recordInstallation(s.getId(), false);

        assertThat(done.getInstallationStatus()).isEqualTo(com.courier.modules.shipment.domain.InstallationStatus.NOT_INSTALLED);
        assertThat(done.getInstallationCharge()).isNull();
        assertThat(charge.getNetAmount()).isEqualByComparingTo("442.50");
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.InstallationCharged.class));
        assertThatThrownBy(() -> service.recordInstallation(s.getId(), true))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already recorded as not installed");
    }

    @Test
    @DisplayName("installation is refused on a shipment booked without it, and before delivery")
    void installationNeedsAnInstallationShipmentThatIsDelivered() {
        Shipment plain = existingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(plain.getId(), COMPANY)).thenReturn(Optional.of(plain));
        assertThatThrownBy(() -> service.recordInstallation(plain.getId(), true))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("not booked with installation");

        Shipment onTheWay = installationShipment(ShipmentStatus.OUT_FOR_DELIVERY, 1);
        assertThatThrownBy(() -> service.recordInstallation(onTheWay.getId(), true))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("once it is delivered");
    }

    @Test
    @DisplayName("installed with no active Installation Charges in the Charges Master: recorded, nothing charged")
    void installedWithoutAChargesMasterRateChargesNothing() {
        Shipment s = installationShipment(ShipmentStatus.DELIVERED, 2);
        var charge = chargeOf(s);

        Shipment done = service.recordInstallation(s.getId(), true);

        assertThat(done.getInstallationStatus()).isEqualTo(com.courier.modules.shipment.domain.InstallationStatus.INSTALLED);
        assertThat(done.getInstallationCharge()).isNull();
        assertThat(charge.getNetAmount()).isEqualByComparingTo("442.50");
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.InstallationCharged.class));
    }

    @Test
    @DisplayName("the delivery person can record the installation with the delivery itself")
    void deliveryRecordsTheInstallation() {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = installationShipment(ShipmentStatus.OUT_FOR_DELIVERY, 1);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true);
        chargeOf(s);

        Shipment done = service.deliver(s.getId(), new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null, null, null,
                null, null, null, false));

        assertThat(done.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(done.getInstallationStatus()).isEqualTo(com.courier.modules.shipment.domain.InstallationStatus.NOT_INSTALLED);
    }

    private static Shipment existingShipment(ShipmentStatus status) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("SHP2607300000001")
                .trackingNumber("AWB2607300000001")
                .bookingDate(LocalDate.of(2026, 7, 30))
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(DELIVERY_BRANCH)
                .pickupPincode(PICKUP_PINCODE)
                .deliveryPincode(DELIVERY_PINCODE)
                .senderName("Asha Shah")
                .senderAddress("221B Baker Street, Pune")
                .senderContact("9876543210")
                .receiverName("Rahul Verma")
                .receiverAddress("12 MG Road, Mumbai")
                .receiverContact("9876500000")
                .serviceTypeId(SERVICE_TYPE)
                .packageTypeId(PACKAGE_TYPE)
                .paymentModeId(PAYMENT_MODE)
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

    private static com.courier.modules.shipment.domain.ShipmentCharge charge(
            UUID shipmentId, String commissionOnBasicFreight, String branchCommissionOnOtherAmount) {
        return com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .shipmentId(shipmentId)
                .commissionOnBasicFreight(new BigDecimal(commissionOnBasicFreight))
                .branchCommissionOnOtherAmount(new BigDecimal(branchCommissionOnOtherAmount))
                .build();
    }

    @Test
    void portalBookingIssuesTheShipmentAtTheQuotedPriceAndLeavesTheBranchWalletAlone() {
        UUID branch = UUID.randomUUID();
        when(branchLookup.findBranch(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(branch, "PUN", "Pune", true)));
        // the branch's counter settings: company service charge 10%, branch 20% of the remaining freight
        when(branchLookup.findCommissionRates(branch, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.CommissionRates(BigDecimal.TEN, new BigDecimal("20"), new BigDecimal("30"))));
        PaymentMode paid = paymentMode(true);
        paid.setCompanyId(COMPANY);
        PaymentMode toPay = paymentMode(false);
        toPay.setCompanyId(COMPANY);
        when(paymentModeRepository.findAll()).thenReturn(List.of(paid, toPay));
        ServiceType surface = serviceType(2);
        surface.setCompanyId(COMPANY);
        when(serviceTypeRepository.findAll()).thenReturn(List.of(surface));
        PackageType box = packageType(null);
        box.setCompanyId(COMPANY);
        when(packageTypeRepository.findAll()).thenReturn(List.of(box));

        var command = new com.courier.modules.shipment.application.command.PortalShipmentCommand(branch, UUID.randomUUID(), "ref-1",
                "411016", "411004", "Acme", "12 MG Road", "9800000001", "Ravi", "5 Park St", "9800000002", "Pune", "Pune",
                "PAID", "OCCPL_STD", "Garments", new BigDecimal("2000"), 1, new BigDecimal("3"), new BigDecimal("3"),
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("150"), BigDecimal.ZERO, new BigDecimal("10"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("28.80"), BigDecimal.ZERO, new BigDecimal("189"), null, false, " DLC-778899 ");

        Shipment saved = service.createFromPortalBooking(command);

        // the item row reads like a staff booking's: the Package Description as its name
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentItem> item =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentItem.class);
        verify(itemRepository).save(item.capture());
        assertThat(item.getValue().getItemName()).isEqualTo("Garments");
        assertThat(item.getValue().getQuantity()).isEqualTo(1);
        assertThat(item.getValue().getWeight()).isEqualByComparingTo("3");

        assertThat(saved.getTrackingNumber()).isNotBlank();
        assertThat(saved.getUcode()).isEqualTo("DLC-778899"); // the U Code from the customer's bulk sheet
        assertThat(saved.getShipmentNumber()).isEqualTo(thisMonth() + "0001");
        assertThat(saved.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> cap =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(cap.capture());
        assertThat(cap.getValue().getNetAmount()).isEqualByComparingTo("189");
        assertThat(cap.getValue().getFreight()).isEqualByComparingTo("150");
        assertThat(cap.getValue().getRoundOff()).isEqualByComparingTo("0.20");
        // commission like a counter booking: company 10% of 150 = 15, branch 20% of 135 = 27 (no other charges)
        assertThat(cap.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("15");
        assertThat(cap.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("27");
        assertThat(cap.getValue().getTotalCommission()).isEqualByComparingTo("42");
        verify(freightCalculationService, never()).calculate(any(), any(), any(), any(), any(), any(), any());
        verify(walletService, never()).debitForBooking(any());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    @Test
    void portalCommissionUsesTheCounterFormulaAndIsZeroWithoutSettings() {
        var charge = com.courier.modules.shipment.domain.ShipmentCharge.builder().build();
        charge.setFreight(new BigDecimal("100"));
        charge.setOtherCharges(new BigDecimal("50"));
        ShipmentServiceImpl.applyPortalCommission(charge,
                new com.courier.modules.shipment.domain.BranchLookupPort.CommissionRates(BigDecimal.TEN, new BigDecimal("20"), new BigDecimal("30")));
        assertThat(charge.getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10");    // 10% of 100
        assertThat(charge.getCommissionOnBasicFreight()).isEqualByComparingTo("18");           // 20% of 90
        assertThat(charge.getBranchCommissionOnOtherAmount()).isEqualByComparingTo("35");      // 70% of 50
        assertThat(charge.getTotalCommission()).isEqualByComparingTo("63");

        ShipmentServiceImpl.applyPortalCommission(charge, null);
        assertThat(charge.getTotalCommission()).isEqualByComparingTo("0");
        assertThat(charge.getCommissionOnBasicFreight()).isEqualByComparingTo("0");
    }

    @Test
    void forwardingStepsMarkTheShipmentAndMoveItToForwarded() {
        UUID id = UUID.randomUUID();
        Shipment s = Shipment.builder().shipmentNumber("PUN-000001").trackingNumber("2611000001").status(ShipmentStatus.BOOKED).build();
        s.setId(id);
        s.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(id, COMPANY)).thenReturn(java.util.Optional.of(s));

        service.beginForward(id, "DELHIVERY", "Delhivery Surface");
        assertThat(s.getForwardState()).isEqualTo("SUBMITTING");
        // a second attempt while one is in progress is refused
        assertThatThrownBy(() -> service.beginForward(id, "SHIPROCKET", "X")).hasMessageContaining("being forwarded");

        service.completeForward(id, new com.courier.modules.shipment.application.command.ForwardRecord(
                "DELHIVERY", "Delhivery Surface", "DL1", "ORD1", "https://lbl", new BigDecimal("180")));

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.FORWARDED);
        assertThat(s.isForwarded()).isTrue();
        assertThat(s.getForwardAwb()).isEqualTo("DL1");
        assertThat(s.getForwardCost()).isEqualByComparingTo("180");
        assertThat(s.getForwardedAt()).isNotNull();
        verify(historyRepository).save(any());
        // a forwarded shipment cannot be cancelled or forwarded again
        assertThat(ShipmentStatus.FORWARDED.isCancellable()).isFalse();
        assertThat(s.forwardBlocker()).contains("already forwarded");
    }

    @Test
    void aRefusedForwardClearsTheAttemptAndAnUnknownOneKeepsItFlagged() {
        UUID id = UUID.randomUUID();
        Shipment s = Shipment.builder().shipmentNumber("PUN-000002").trackingNumber("2611000002").status(ShipmentStatus.IN_SCAN).build();
        s.setId(id);
        s.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(id, COMPANY)).thenReturn(java.util.Optional.of(s));

        service.beginForward(id, "DELHIVERY", "Delhivery Surface");
        service.abandonForward(id, false, "Pincode not serviceable");
        assertThat(s.getForwardState()).isNull();
        assertThat(s.getForwardProvider()).isNull();
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);

        service.beginForward(id, "DELHIVERY", "Delhivery Surface");
        service.abandonForward(id, true, "timeout");
        assertThat(s.getForwardState()).isEqualTo("UNKNOWN");
        assertThat(s.getForwardNote()).isEqualTo("timeout");
        assertThat(s.forwardBlocker()).contains("could not be confirmed");
        assertThatThrownBy(() -> service.beginForward(id, "SHIPROCKET", "X")).hasMessageContaining("could not be confirmed");
    }

    private static ServiceType serviceType(int deliveryDays) {
        ServiceType serviceType = new ServiceType();
        serviceType.setCode("STD");
        serviceType.setDeliveryDays(deliveryDays);
        return serviceType;
    }

    private static PackageType packageType(BigDecimal maxWeightKg) {
        PackageType packageType = new PackageType();
        packageType.setCode("BOX");
        packageType.setMaxWeightKg(maxWeightKg);
        return packageType;
    }

    private static PaymentMode paymentMode(boolean collectAtBooking) {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode(collectAtBooking ? "PAID" : "TO_PAY");
        paymentMode.setCollectAtBooking(collectAtBooking);
        paymentMode.setCollectAtDelivery(!collectAtBooking);
        return paymentMode;
    }

    private static PricingResult pricingResult(BigDecimal netAmount) {
        return pricingResult(new BigDecimal("100.00"), netAmount);
    }

    private static PricingResult pricingResult(BigDecimal freight, BigDecimal netAmount) {
        Route route = mock(Route.class);
        when(route.getId()).thenReturn(UUID.randomUUID());
        when(route.getCode()).thenReturn("PNQ_BOM");
        Rate rate = mock(Rate.class);
        when(rate.getId()).thenReturn(UUID.randomUUID());
        when(rate.getRateCode()).thenReturn("RATE-PNQ-BOM-STD");

        return new PricingResult(route, rate, new BigDecimal("5.000"), BigDecimal.ZERO,
                new BigDecimal("5.000"), freight, new BigDecimal("10.00"),
                new BigDecimal("5.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(),
                new BigDecimal("20.70"), BigDecimal.ZERO, new BigDecimal("0.30"), netAmount, null);
    }

    private static FreightCalculationResult freightCalculationResult(BigDecimal baseFreight, BigDecimal odaCharge) {
        boolean odaApplicable = odaCharge.signum() > 0;
        return new FreightCalculationResult(UUID.randomUUID(), BOOKING_BRANCH, "PUNE", "Pune Hub",
                UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune",
                new BigDecimal("5.000"), "1-15 KG", new BigDecimal("20.00"), baseFreight, odaApplicable, odaCharge,
                baseFreight.add(odaCharge));
    }

    // ------------------------------------------------ the operator's final amount (V193)

    private void netAmountLimits(String down, String up, String gst) {
        when(companySettingsService.get()).thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                .toPayCharge(BigDecimal.ZERO).gstPercentage(new BigDecimal(gst))
                .netAmountMaxDecreasePercent(new BigDecimal(down)).netAmountMaxIncreasePercent(new BigDecimal(up)).build());
    }

    @Test
    @DisplayName("final amount: within the company's limits and with a reason; unchanged or absent means the system amount")
    void finalAmountLimits() {
        netAmountLimits("10", "50", "18");
        BigDecimal system = new BigDecimal("500");

        assertThat(service.requireFinalAmountAllowed(null, null, system)).isNull();
        assertThat(service.requireFinalAmountAllowed(new BigDecimal("500.00"), null, system)).isNull();
        assertThat(service.requireFinalAmountAllowed(new BigDecimal("450"), "regular customer", system))
                .isEqualByComparingTo("450");
        assertThat(service.requireFinalAmountAllowed(new BigDecimal("750"), "extra handling", system))
                .isEqualByComparingTo("750");
        assertThatThrownBy(() -> service.requireFinalAmountAllowed(new BigDecimal("449"), "too low", system))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 10% below 500: at least 450");
        assertThatThrownBy(() -> service.requireFinalAmountAllowed(new BigDecimal("751"), "too high", system))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 50% above 500: at most 750");
        assertThatThrownBy(() -> service.requireFinalAmountAllowed(new BigDecimal("480"), "  ", system))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");
    }

    @Test
    @DisplayName("final amount: the difference splits into freight and GST at the company GST %, commission follows freight")
    void finalAmountSplitsIntoFreightAndGst() {
        netAmountLimits("10", "50", "18");
        com.courier.modules.shipment.domain.ShipmentCharge charge = com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .freight(new BigDecimal("400.00")).gstAmount(new BigDecimal("72.00")).roundOff(new BigDecimal("3.00"))
                .otherCharges(new BigDecimal("25.00")).branchCommissionOnOtherAmount(new BigDecimal("5.00"))
                .netAmount(new BigDecimal("500.00")).build();
        Branch branch = Branch.builder().branchCode("PUNE").commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(new BigDecimal("10.00")).build();

        service.applyFinalAmount(charge, new BigDecimal("441.00"), " regular customer ", branch, new BigDecimal("18"));

        // -59 = -50 freight (59 × 100 / 118) and -9 GST.
        assertThat(charge.getNetAmount()).isEqualByComparingTo("441");
        assertThat(charge.getFreight()).isEqualByComparingTo("350");
        assertThat(charge.getGstAmount()).isEqualByComparingTo("63");
        assertThat(charge.getFreight().add(charge.getOtherCharges()).add(charge.getGstAmount()).add(charge.getRoundOff()))
                .isEqualByComparingTo(charge.getNetAmount());
        assertThat(charge.getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("35");   // 10% of 350
        assertThat(charge.getCommissionOnBasicFreight()).isEqualByComparingTo("63");          // 20% of 315
        assertThat(charge.getTotalCommission()).isEqualByComparingTo("103");                  // 35 + 63 + 5
        assertThat(charge.getSystemNetAmount()).isEqualByComparingTo("500");
        assertThat(charge.getFinalAmountReason()).isEqualTo("regular customer");
    }

    @Test
    @DisplayName("the U Code typed at booking is saved trimmed; blank means none")
    void ucodeSaved() {
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .defaultChargeableWeightKg(BigDecimal.ZERO).build());
        CreateShipmentCommand c = command();
        CreateShipmentCommand withCode = new CreateShipmentCommand(
                c.bookingBranchId(),
                c.manualShipmentNumber(),
                c.pickupPincode(),
                c.deliveryPincode(),
                c.senderName(),
                c.senderAddress(),
                c.senderContact(),
                c.receiverName(),
                c.receiverAddress(),
                c.receiverContact(),
                c.serviceTypeId(),
                c.packageTypeId(),
                c.paymentModeId(),
                c.shipmentType(),
                c.bookingDate(),
                c.declaredValue(),
                c.numberOfPackages(),
                c.remarks(),
                c.otherCharges(),
                c.odaCharge(),
                c.freightFactorOverride(),
                c.items(),
                c.actualWeight(),
                c.length(),
                c.width(),
                c.height(),
                c.crossing(),
                c.crossingBranchIds(),
                c.crossingCharge(),
                c.invoiceValue(),
                c.ewayBill(),
                c.destinationAreaId(),
                c.ratePerKgOverride(),
                c.appointmentDelivery(),
                c.appointmentDate(),
                c.appointmentTimeSlot(),
                c.appointmentDeliveryCharge(),
                c.insuranceApplicable(),
                c.deliveryType(),
                c.doorDeliveryCharge(),
                c.flowType(),
                c.deliveryBranchId(),
                c.businessCustomerId(),
                c.codAmount(),
                c.finalAmount(),
                c.finalAmountReason(),
                c.additionalCharges(),
                " 1234567890 ");

        assertThat(service.create(withCode).getUcode()).isEqualTo("1234567890");
        assertThat(service.create(command()).getUcode()).isNull();
    }

    @Test
    @DisplayName("a reverse booking is saved as a return pickup; it needs the business customer")
    void reverseBooking() {
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .defaultChargeableWeightKg(BigDecimal.ZERO).build());
        assertThatThrownBy(() -> service.create(reverse(command(), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("business customer");

        Shipment s = service.create(reverse(command(), UUID.randomUUID()));
        assertThat(s.isReturnPickup()).isTrue();
        assertThat(service.create(command()).isReturnPickup()).isFalse();
    }

    private static CreateShipmentCommand reverse(CreateShipmentCommand c, UUID customerId) {
        return new CreateShipmentCommand(
                c.bookingBranchId(),
                c.manualShipmentNumber(),
                c.pickupPincode(),
                c.deliveryPincode(),
                c.senderName(),
                c.senderAddress(),
                c.senderContact(),
                c.receiverName(),
                c.receiverAddress(),
                c.receiverContact(),
                c.serviceTypeId(),
                c.packageTypeId(),
                c.paymentModeId(),
                c.shipmentType(),
                c.bookingDate(),
                c.declaredValue(),
                c.numberOfPackages(),
                c.remarks(),
                c.otherCharges(),
                c.odaCharge(),
                c.freightFactorOverride(),
                c.items(),
                c.actualWeight(),
                c.length(),
                c.width(),
                c.height(),
                c.crossing(),
                c.crossingBranchIds(),
                c.crossingCharge(),
                c.invoiceValue(),
                c.ewayBill(),
                c.destinationAreaId(),
                c.ratePerKgOverride(),
                c.appointmentDelivery(),
                c.appointmentDate(),
                c.appointmentTimeSlot(),
                c.appointmentDeliveryCharge(),
                c.insuranceApplicable(),
                c.deliveryType(),
                c.doorDeliveryCharge(),
                c.flowType(),
                c.deliveryBranchId(),
                customerId,
                c.codAmount(),
                c.finalAmount(),
                c.finalAmountReason(),
                c.additionalCharges(),
                c.ucode(),
                true);
    }

    static com.courier.modules.charge.domain.CustomerBookingSettingRepository bookingSettingsMock() {
        return org.mockito.Mockito.mock(com.courier.modules.charge.domain.CustomerBookingSettingRepository.class);
    }

    // ------------------------------------------------ recalculate a credit customer's charges

    private Shipment creditBooking(UUID customerId, com.courier.modules.shipment.domain.ShipmentCharge stored) {
        Shipment s = existingShipment(ShipmentStatus.DELIVERED);
        s.setBusinessCustomerId(customerId);
        PaymentMode tbb = new PaymentMode();
        tbb.setCode("TBB");
        tbb.setName("TBB");
        tbb.setRequiresCreditAccount(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbb);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(shipmentPaymentService.findForEdit(s.getId(), COMPANY)).thenReturn(Optional.empty());
        return s;
    }

    @Test
    @DisplayName("Recalculate charges: a booking from before weights were rounded up is charged on the next full kg, written only on apply")
    void recalculateRoundsTheWeightUp() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setChargeableWeight(new BigDecimal("2.300"));

        var preview = service.recalculateCreditCharges(s.getId(), false, null);

        assertThat(preview.notes()).anyMatch(n -> n.contains("rounded up from 2.3"));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("2.3");

        service.recalculateCreditCharges(s.getId(), true, "Weight rule");

        assertThat(s.getChargeableWeight()).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("Recalculate charges: a new freight is saved even when the total rounds to the same amount (42 without GST and 35 with it are both 40)")
    void recalculateSavesANewFreightAtTheSameTotal() {
        freightPerKg("35");
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("42.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setActualWeight(BigDecimal.ONE);
        s.setChargeableWeight(BigDecimal.ONE);
        stored.setNetAmount(service.recalculateCreditCharges(s.getId(), false, null).newNet());

        var preview = service.recalculateCreditCharges(s.getId(), false, null);
        assertThat(preview.newNet()).isEqualByComparingTo(preview.previousNet());
        assertThat(preview.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGES);
        assertThat(preview.notes()).anyMatch(n -> n.startsWith("Same total"));

        // The round-off run never brings in a new rate.
        assertThat(service.recalculateForRoundOff(s.getId(), true, "x").outcome()).isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        s.setActualWeight(new BigDecimal("0.600"));   // its weight was rounded, but that is not why the freight differs
        assertThat(service.recalculateForRoundOff(s.getId(), true, "x").outcome()).isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        s.setActualWeight(BigDecimal.ONE);
        verify(chargeRepository, never()).save(any());

        assertThat(service.recalculateCreditCharges(s.getId(), true, "New rate").outcome())
                .isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> charge =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("35");

        // Run again: nothing is left to change.
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(charge.getValue()));
        assertThat(service.recalculateCreditCharges(s.getId(), false, null).outcome())
                .isEqualTo(ShipmentService.ChargeRecalculation.UNCHANGED);
    }

    @Test
    @DisplayName("Recalculate charges: a freight that changes names the zone rate used today")
    void recalculateNamesTheZoneRateUsed() {
        var priced = mock(FreightCalculationResult.class, org.mockito.AdditionalAnswers.delegatesTo(
                freightCalculationResult(new BigDecimal("35.00"), BigDecimal.ZERO)));
        org.mockito.Mockito.doReturn("Zone tariff CUST-PUNE: PUNE → MAHARASHTRA").when(priced).customerZoneName();
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any())).thenReturn(priced);
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("42.00"))
                .netAmount(new BigDecimal("40.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);

        assertThat(service.recalculateCreditCharges(s.getId(), false, null).notes())
                .contains("Freight from 42 to 35, on today's rate: Zone tariff CUST-PUNE: PUNE → MAHARASHTRA.");

        stored.setFreight(new BigDecimal("35.00"));
        assertThat(service.recalculateCreditCharges(s.getId(), false, null).notes()).noneMatch(n -> n.startsWith("Freight from"));
    }

    @Test
    @DisplayName("Recalculate charges: a shipment of the old software is priced from the rate card too, for its number of packages")
    void recalculatePricesAnOldSoftwareShipment() {
        freightPerKg("100");
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(BigDecimal.ZERO).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setLegacyOrderId("OLD-1");
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.OLD_SOFTWARE);
        s.setNumberOfPackages(4);
        when(itemRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());

        // No amount yet: an ODA-only run must not turn it into a bill of ODA alone.
        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("rate is not set up yet");

        var done = service.recalculateCreditCharges(s.getId(), true, "Old software, not billed");

        assertThat(done.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        assertThat(done.newNet()).isPositive();
        org.mockito.ArgumentCaptor<FreightCalculationService.TariffInput> input = org.mockito.ArgumentCaptor.forClass(FreightCalculationService.TariffInput.class);
        verify(freightCalculationService, org.mockito.Mockito.atLeastOnce()).calculate(any(), any(), any(), any(), any(), any(), input.capture());
        assertThat(input.getValue().pieces()).isEqualTo(4);
    }

    @Test
    @DisplayName("Recalculate charges: an old-software shipment keeps its amount when the rate card gives no freight")
    void recalculateKeepsAnOldSoftwareAmountWithoutFreight() {
        freightPerKg("0");
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setLegacyOrderId("OLD-1");

        var r = service.recalculateCreditCharges(s.getId(), true, "x");

        assertThat(r.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        assertThat(r.newNet()).isEqualByComparingTo("50");
        verify(chargeRepository, never()).save(any());
    }

    /** Freight at {@code rate} for each kg charged, so the weight the booking is priced on shows in its amount. */
    // ------------------------------------------------ billing weight of bookings saved before V309

    @Test
    @DisplayName("Billing weight: a booking priced from a 0.001–20 kg Fixed slab gets 20 kg, also after its amount was changed on the proforma")
    void fillBillingWeightFromTheFixedSlab() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("200.00"), BigDecimal.ZERO).withBillingWeight(new BigDecimal("20.000")));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("180.00"))
                .finalAmountReason("Proforma PF/2026-27/0184: agreed").build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setChargeableWeight(new BigDecimal("10.000"));

        assertThat(service.fillBillingWeight(s.getId())).isEqualByComparingTo("20");
        assertThat(stored.getBillingWeight()).isEqualByComparingTo("20");
        assertThat(stored.getFreight()).isEqualByComparingTo("180.00");   // no amount changes
        assertThat(service.fillBillingWeight(s.getId())).as("already filled").isNull();
    }

    @Test
    @DisplayName("Billing weight: a typed Rate/KG, or a Per Kg price, keeps the chargeable weight")
    void fillBillingWeightLeavesPerKgAlone() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("1650.00"), BigDecimal.ZERO));
        var perKg = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("1650.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), perKg);
        s.setChargeableWeight(new BigDecimal("110.000"));
        assertThat(service.fillBillingWeight(s.getId())).isNull();
        assertThat(perKg.getBillingWeight()).isNull();

        var typed = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("150.00"))
                .ratePerKgOverride(new BigDecimal("15")).build();
        Shipment t = creditBooking(UUID.randomUUID(), typed);
        t.setChargeableWeight(new BigDecimal("10.000"));
        assertThat(service.fillBillingWeight(t.getId())).isNull();
    }

    private void freightPerKg(String rate) {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any())).thenAnswer(i ->
                freightCalculationResult(new BigDecimal(rate).multiply(i.getArgument(3, BigDecimal.class)).setScale(2), BigDecimal.ZERO));
    }

    @Test
    @DisplayName("Round-off only: changed when the round-off is the whole difference, before or after the weight itself was rounded")
    void roundOffOnlyChangesAPureRoundOff() {
        freightPerKg("100");
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(BigDecimal.ONE).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setActualWeight(new BigDecimal("2.500"));
        s.setChargeableWeight(new BigDecimal("2.500"));
        BigDecimal booked = com.courier.modules.pricing.domain.ChargeableWeightCalculator.beforeRoundOff(new BigDecimal("2.5"),
                () -> service.recalculateCreditCharges(s.getId(), false, null).newNet());
        stored.setNetAmount(booked);

        for (String saved : List.of("2.500", "3.000")) {   // 3.000: after the data fix rounded the shipment's weight
            s.setChargeableWeight(new BigDecimal(saved));
            var preview = service.recalculateForRoundOff(s.getId(), false, null);
            assertThat(preview.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGES);
            assertThat(preview.previousNet()).isEqualByComparingTo(booked);
            assertThat(preview.newNet()).isGreaterThan(booked);
            assertThat(preview.notes()).containsOnlyOnce("Chargeable weight rounded up from 2.5 to 3 kg.");
        }
        verify(chargeRepository, never()).save(any());

        assertThat(service.recalculateForRoundOff(s.getId(), true, "Weight round-off").outcome())
                .isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("3");
        verify(chargeRepository).save(any());
    }

    @Test
    @DisplayName("Round-off only: a booking made without GST stays without it, though the customer's bookings carry GST today")
    void roundOffOnlyKeepsABookingWithoutGst() {
        freightPerKg("100");
        var customerGst = mock(com.courier.modules.customerbilling.application.CustomerGst.class);
        when(customerGst.percent(any())).thenReturn(new BigDecimal("18.00"));
        service.setCustomerGst(customerGst);
        // The engine answers with the rate it was asked for, on a freight of 100.00.
        when(pricingEngine.calculate(any())).thenAnswer(call -> {
            BigDecimal gst = call.<com.courier.modules.pricing.application.command.PricingCommand>getArgument(0).gstPercentage();
            BigDecimal z = BigDecimal.ZERO;
            return new PricingResult(null, null, z, z, z, new BigDecimal("100.00"), z, z, z, z, z, List.of(), gst, z, z,
                    new BigDecimal("100.00").add(gst), null, gst);
        });
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("250"))
                .gstAmount(BigDecimal.ZERO).netAmount(new BigDecimal("250")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setActualWeight(new BigDecimal("2.500"));
        s.setChargeableWeight(new BigDecimal("3.000"));

        var done = service.recalculateForRoundOff(s.getId(), true, "Weight round-off");
        assertThat(done.outcome()).as(done.message()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        assertThat(done.newNet()).isEqualByComparingTo("300");
        assertThat(service.recalculateCreditCharges(s.getId(), false, null).newNet()).isEqualByComparingTo("355");   // Everything adds it
    }

    @Test
    @DisplayName("Round-off only: left alone when the rates changed too, or when the weight was never rounded")
    void roundOffOnlyLeavesOtherChangesAlone() {
        freightPerKg("100");
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setActualWeight(new BigDecimal("2.500"));
        s.setChargeableWeight(new BigDecimal("2.500"));

        var rateChanged = service.recalculateForRoundOff(s.getId(), true, "Weight round-off");
        assertThat(rateChanged.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        assertThat(rateChanged.message()).contains("also changed since it was booked").contains("booked at 50");
        assertThat(rateChanged.newNet()).isEqualByComparingTo("50");

        s.setActualWeight(new BigDecimal("3.000"));
        s.setChargeableWeight(new BigDecimal("3.000"));
        assertThat(service.recalculateForRoundOff(s.getId(), true, "Weight round-off").message()).contains("not rounded off");
        verify(chargeRepository, never()).save(any());
    }

    private com.courier.modules.oda.application.OdaChargeService odaIs(com.courier.modules.oda.application.OdaChargeService.OdaCharge oda) {
        var odaCharges = mock(com.courier.modules.oda.application.OdaChargeService.class);
        when(odaCharges.charge(any())).thenReturn(Optional.ofNullable(oda));
        service.setOdaCharges(odaCharges);
        return odaCharges;
    }

    private static com.courier.modules.oda.application.OdaChargeService.OdaCharge oda(String amount) {
        return new com.courier.modules.oda.application.OdaChargeService.OdaCharge(true, "413130", 121, new BigDecimal(amount), "121 km, 8 kg, company ODA rates");
    }

    @Test
    @DisplayName("ODA only: the ODA charge and its GST are added, corrected or left; freight, other charges, commission and weight stay")
    void odaOnlyChangesNothingElse() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("490"))
                .otherCharges(new BigDecimal("10")).codCharge(new BigDecimal("100")).docketCharge(new BigDecimal("10"))
                .gstAmount(new BigDecimal("108")).netAmount(new BigDecimal("708"))
                .commissionOnBasicFreight(new BigDecimal("49")).totalCommission(new BigDecimal("49")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setActualWeight(new BigDecimal("7.500"));
        s.setChargeableWeight(new BigDecimal("7.500"));
        BigDecimal gst = companySettingsService.get().getGstPercentage();
        BigDecimal rate = gst == null ? BigDecimal.ZERO : gst;
        var odaCharges = odaIs(oda("300.00"));

        var preview = service.recalculateForOda(s.getId(), false, null);
        assertThat(preview.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGES);
        assertThat(preview.notes()).containsExactly("ODA: 121 km, 8 kg, company ODA rates");
        assertThat(stored.getOdaCharge()).isEqualByComparingTo("0");   // a preview changes nothing
        assertThat(stored.getNetAmount()).isEqualByComparingTo("708");
        verify(chargeRepository, never()).save(any());

        assertThat(service.recalculateForOda(s.getId(), true, "ODA charge").outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        BigDecimal odaGst = new BigDecimal("300").multiply(rate).movePointLeft(2);
        assertThat(stored.getOdaCharge()).isEqualByComparingTo("300");
        assertThat(stored.getGstAmount()).isEqualByComparingTo(new BigDecimal("108").add(odaGst));
        assertThat(stored.getNetAmount()).isEqualByComparingTo(preview.newNet());
        assertThat(stored.getNetAmount().subtract(stored.getRoundOff())).isEqualByComparingTo(new BigDecimal("1008").add(odaGst));
        assertThat(stored.getFreight()).isEqualByComparingTo("490");
        assertThat(stored.getOtherCharges()).isEqualByComparingTo("10");
        assertThat(stored.getDocketCharge()).isEqualByComparingTo("10");
        assertThat(stored.getCodCharge()).isEqualByComparingTo("100");
        assertThat(stored.getTotalCommission()).isEqualByComparingTo("49");
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("7.5");
        org.mockito.ArgumentCaptor<com.courier.modules.oda.application.OdaChargeService.Shipment> asked =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.oda.application.OdaChargeService.Shipment.class);
        verify(odaCharges, org.mockito.Mockito.atLeastOnce()).charge(asked.capture());
        assertThat(asked.getValue().chargeableKg()).isEqualByComparingTo("8");   // charged on the next full kg, as a booking
        verify(freightCalculationService, never()).calculate(any(), any(), any(), any(), any(), any(), any());   // no rate card needed

        // Run again: already right. Lower ODA rates bring it down.
        assertThat(service.recalculateForOda(s.getId(), true, "ODA charge").outcome()).isEqualTo(ShipmentService.ChargeRecalculation.UNCHANGED);
        odaIs(oda("0.00"));
        assertThat(service.recalculateForOda(s.getId(), true, "ODA charge").notes()).contains("Lower than before.");
        assertThat(stored.getOdaCharge()).isEqualByComparingTo("0");
        assertThat(stored.getGstAmount()).isEqualByComparingTo("108");
        assertThat(stored.getNetAmount().subtract(stored.getRoundOff())).isEqualByComparingTo("708");
    }

    @Test
    @DisplayName("ODA only: its GST is the customer's own percentage, as at booking")
    void odaOnlyTakesTheCustomersGst() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("500"))
                .gstAmount(new BigDecimal("60")).netAmount(new BigDecimal("560")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        var customerGst = mock(com.courier.modules.customerbilling.application.CustomerGst.class);
        when(customerGst.percent(s.getBusinessCustomerId())).thenReturn(new BigDecimal("12.00"));
        service.setCustomerGst(customerGst);
        odaIs(oda("300.00"));

        service.recalculateForOda(s.getId(), true, "ODA charge");
        assertThat(stored.getGstAmount()).isEqualByComparingTo("96");
        assertThat(stored.getNetAmount().subtract(stored.getRoundOff())).isEqualByComparingTo("896");
    }

    @Test
    @DisplayName("ODA only: skipped without ODA rates, without a distance, while the rate is pending and for a typed final amount")
    void odaOnlySkips() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().odaCharge(new BigDecimal("50")).netAmount(new BigDecimal("500")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);

        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("No ODA rates");
        odaIs(null);
        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("No ODA rates");
        odaIs(new com.courier.modules.oda.application.OdaChargeService.OdaCharge(true, "413130", null, new BigDecimal("0.00"), "no distance", true));
        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("413130").contains("no distance");
        odaIs(oda("300.00"));
        s.setRatePending(true);
        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("rate is not set up");
        s.setRatePending(false);
        stored.setFinalAmountReason("Agreed on call");
        assertThat(service.recalculateForOda(s.getId(), true, "x").message()).contains("typed by hand");
        verify(chargeRepository, never()).save(any());
        assertThat(stored.getOdaCharge()).isEqualByComparingTo("50");
    }

    @Test
    @DisplayName("Recalculate charges: the customer's minimum weight raises it, and lowering or removing the minimum brings it back")
    void recalculateFollowsTheCustomersMinimum() {
        UUID customerId = UUID.randomUUID();
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(customerId, stored);
        s.setActualWeight(new BigDecimal("2.300"));
        s.setVolumetricWeight(BigDecimal.ZERO);
        s.setChargeableWeight(new BigDecimal("3.000"));
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setMinChargeableWeight(new BigDecimal("10"));
        when(bookingSettings.findForCustomer(COMPANY, customerId)).thenReturn(List.of(row));

        assertThat(service.recalculateCreditCharges(s.getId(), true, "Minimum set").notes())
                .anyMatch(n -> n.contains("from 3 to 10 kg: the customer's minimum"));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("10");
        assertThat(s.getMinWeightApplied()).isEqualByComparingTo("10");

        stored.setNetAmount(new BigDecimal("50.00"));   // another total, so there is something to write
        row.setMinChargeableWeight(new BigDecimal("5"));
        service.recalculateCreditCharges(s.getId(), true, "Minimum lowered");
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("5");

        stored.setNetAmount(new BigDecimal("50.00"));   // another total, so there is something to write
        row.setMinChargeableWeight(null);
        assertThat(service.recalculateCreditCharges(s.getId(), true, "Minimum removed").notes())
                .anyMatch(n -> n.contains("no longer applies"));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("3");
        assertThat(s.getMinWeightApplied()).isNull();
    }

    @Test
    @DisplayName("Recalculate charges: a document keeps its grams, by its package type even when saved as NON_DOCUMENT")
    void recalculateKeepsADocumentInGrams() {
        PackageType document = packageType(null);
        document.setDocumentType(true);
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(document);
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setShipmentType(com.courier.modules.shipment.domain.ShipmentType.NON_DOCUMENT);
        s.setChargeableWeight(new BigDecimal("0.250"));

        var applied = service.recalculateCreditCharges(s.getId(), true, "Weight rule");

        assertThat(applied.notes()).noneMatch(n -> n.contains("rounded up"));
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("0.25");
    }

    @Test
    @DisplayName("Recalculate charges: priced from the customer's charges now; a typed charge and typed Other stay; written only on apply")
    void recalculateCreditCharges() {
        UUID customerId = UUID.randomUUID();
        com.courier.modules.charge.domain.BookingChargeRate reverse = com.courier.modules.charge.domain.BookingChargeRate.of(
                customerId, com.courier.modules.charge.domain.BookingChargeCode.REVERSE_PICKUP);
        reverse.set(com.courier.modules.charge.domain.BookingChargeCalc.FIXED, new BigDecimal("300"), null, true);
        when(bookingChargeRates.findCustomerRates(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(reverse));
        var row = com.courier.modules.charge.domain.CustomerBookingSetting.of(customerId, null, null);
        row.setFovPercent(new BigDecimal("0.2"));
        row.setFovMin(new BigDecimal("150"));
        when(bookingSettings.findForCustomer(any(), org.mockito.ArgumentMatchers.eq(customerId))).thenReturn(List.of(row));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .netAmount(new BigDecimal("50.00")).otherCharges(new BigDecimal("65.00")).build();
        Shipment s = creditBooking(customerId, stored);
        s.setReturnPickup(true);   // a reverse shipment: its reverse pick up charge applies
        when(bookingChargeLines.findForShipment(COMPANY, s.getId())).thenReturn(List.of(
                com.courier.modules.charge.domain.ShipmentBookingCharge.of(s.getId(),
                        com.courier.modules.charge.domain.BookingChargeCode.HANDLING, new BigDecimal("40.00"))));

        var preview = service.recalculateCreditCharges(s.getId(), false, null);

        assertThat(preview.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGES);
        assertThat(preview.previousNet()).isEqualByComparingTo("50");
        assertThat(preview.newNet()).isGreaterThan(new BigDecimal("500"));
        verify(chargeRepository, never()).save(any());
        verify(bookingChargeLines, never()).save(any());
        assertThat(s.isInsuranceApplicable()).isFalse();
        // Each charge before and after: the Charges Master lines out of Other, typed Other on its own row.
        java.util.Map<String, ShipmentService.ChargePart> parts = preview.parts().stream()
                .collect(java.util.stream.Collectors.toMap(ShipmentService.ChargePart::code, p -> p));
        assertThat(parts.get("FREIGHT").before()).isEqualByComparingTo("0");
        assertThat(parts.get("FREIGHT").after()).isEqualByComparingTo("100");
        assertThat(parts.get("HANDLING").before()).isEqualByComparingTo("40");
        assertThat(parts.get("HANDLING").after()).isEqualByComparingTo("40");
        assertThat(parts.get("HANDLING_RATE").after()).isEqualByComparingTo("5");
        assertThat(parts.get("REVERSE_PICKUP").before()).isEqualByComparingTo("0");
        assertThat(parts.get("REVERSE_PICKUP").after()).isEqualByComparingTo("300");
        assertThat(parts.get("OTHER_TYPED").before()).isEqualByComparingTo("25");
        assertThat(parts.get("OTHER_TYPED").after()).isEqualByComparingTo("25");
        assertThat(parts.get("FOV").after()).isEqualByComparingTo("150");
        assertThat(parts.get("NET").before()).isEqualByComparingTo("50");
        assertThat(parts.get("NET").after()).isEqualByComparingTo(preview.newNet());
        assertThat(preview.parts().get(preview.parts().size() - 1).code()).isEqualTo("NET");

        var done = service.recalculateCreditCharges(s.getId(), true, "Rate card set up late");
        assertThat(done.parts()).isEqualTo(preview.parts());

        assertThat(done.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        assertThat(done.newNet()).isEqualByComparingTo(preview.newNet());
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> charge =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        // typed 25 + the HANDLING ticked at booking (kept at 40) + the customer's REVERSE_PICKUP 300
        assertThat(charge.getValue().getOtherCharges()).isEqualByComparingTo("365");
        assertThat(charge.getValue().getInsuranceCharge()).isEqualByComparingTo("150");
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("100");
        assertThat(s.isInsuranceApplicable()).isTrue();
        org.mockito.ArgumentCaptor<com.courier.modules.charge.domain.ShipmentBookingCharge> lines =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.charge.domain.ShipmentBookingCharge.class);
        verify(bookingChargeLines, org.mockito.Mockito.atLeastOnce()).save(lines.capture());
        assertThat(lines.getAllValues()).extracting(com.courier.modules.charge.domain.ShipmentBookingCharge::getCode)
                .containsExactly(com.courier.modules.charge.domain.BookingChargeCode.REVERSE_PICKUP);
        verify(bookingChargeLines, never()).delete(any());   // the HANDLING line stays as it was
        verify(auditService).record(any(), any(), org.mockito.ArgumentMatchers.eq(s.getId()),
                org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>argThat(d -> "Rate card set up late".equals(d.get("reason"))
                        && "50".equals(d.get("previousNetAmount"))));
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("Recalculate charges: skipped for a non-credit mode, a recorded payment and a typed final amount")
    void recalculateCreditChargesSkips() {
        UUID customerId = UUID.randomUUID();
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("50.00")).build();
        Shipment s = creditBooking(customerId, stored);

        stored.setFinalAmountReason("Agreed on call");
        assertThat(service.recalculateCreditCharges(s.getId(), true, "x").message()).contains("typed by hand");
        stored.setFinalAmountReason(null);

        when(shipmentPaymentService.findForEdit(s.getId(), COMPANY)).thenReturn(Optional.of(
                mock(com.courier.modules.shipment.domain.ShipmentPayment.class)));
        assertThat(service.recalculateCreditCharges(s.getId(), true, "x").message()).contains("payment");
        when(shipmentPaymentService.findForEdit(s.getId(), COMPANY)).thenReturn(Optional.empty());

        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        assertThat(service.recalculateCreditCharges(s.getId(), true, "x").message()).contains("Not a credit booking");

        s.setBusinessCustomerId(null);
        s.setLegacyOrderId("OLD-1");
        assertThat(service.recalculateCreditCharges(s.getId(), true, "x").message()).contains("Not a business customer");
        s.setLegacyOrderId(null);
        s.setBusinessCustomerId(null);
        assertThat(service.recalculateCreditCharges(s.getId(), true, "x").outcome())
                .isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        verify(chargeRepository, never()).save(any());
    }

    // ------------------------------------------------ a credit booking without a rate (V302)

    private static final String NO_RATE = "Rate card X has no AIR DOC rate to zone NORTH.";

    private static FreightCalculationResult noRate() {
        BigDecimal zero = BigDecimal.ZERO;
        return new FreightCalculationResult(null, BOOKING_BRANCH, "PUNE", "Pune Hub", UUID.randomUUID(), "PUN", "Pune",
                UUID.randomUUID(), DELIVERY_PINCODE, "Pune", new BigDecimal("5.000"), "Rate pending", zero, zero, false, zero,
                zero, null, zero, null, false, null, NO_RATE);
    }

    private void priceIs(FreightCalculationResult r) {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any())).thenReturn(r);
    }

    @Test
    @DisplayName("without a rate: a credit booking is saved as rate pending with no freight; cash, or a typed Rate/KG, is refused")
    void creditBookingWithoutARate() {
        priceIs(noRate());
        assertThatThrownBy(() -> service.create(withCustomer(command(), UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(NO_RATE).hasMessageContaining("Only a credit booking");
        PaymentMode tbb = new PaymentMode();
        tbb.setCode("TBB");
        tbb.setName("TBB");
        tbb.setRequiresCreditAccount(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbb);
        assertThatThrownBy(() -> service.create(withCustomer(commandWithRatePerKgOverride(BigDecimal.TEN), UUID.randomUUID())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("without an amount");
        verify(shipmentRepository, never()).save(any());

        assertThat(service.create(withCustomer(command(), UUID.randomUUID())).isRatePending()).isTrue();
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> charge =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("0");

        priceIs(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        assertThat(service.create(withCustomer(command(), UUID.randomUUID())).isRatePending()).isFalse();
    }

    private void freeOfCostMode(String code) {
        PaymentMode foc = new PaymentMode();
        foc.setCode(code);
        foc.setName("FOC");
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(foc);
    }

    /** Every money column of a charge, by its getter: one added later is checked too. */
    private static void assertNothingCharged(com.courier.modules.shipment.domain.ShipmentCharge c) {
        for (var m : com.courier.modules.shipment.domain.ShipmentCharge.class.getDeclaredMethods()) {
            if (!m.getName().startsWith("get") || m.getReturnType() != BigDecimal.class || m.getParameterCount() > 0
                    || m.getName().equals("getAppliedFreightFactor")) {
                continue;
            }
            try {
                BigDecimal v = (BigDecimal) m.invoke(c);
                assertThat(v == null ? BigDecimal.ZERO : v).as(m.getName()).isEqualByComparingTo("0");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    @DisplayName("FOC: booked at 0 whatever is typed (ODA, Rate/KG), no commission, no wallet, no To-Pay charge; the preview says the same")
    void freeOfCostBookingIsZero() {
        freeOfCostMode("FOC");
        configureToPayCharge("50.00");
        CreateShipmentCommand typed = commandWithOdaOverride(new BigDecimal("250"));

        assertNothingCharged(service.preview(typed).charges().charge());
        service.create(typed);

        assertNothingCharged(lastSavedCharge());
        verify(walletService, never()).getForBranch(any());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
        service.create(commandWithRatePerKgOverride(new BigDecimal("99")));
        assertNothingCharged(lastSavedCharge());
    }

    @Test
    @DisplayName("FOC: needs no rate, and is not left waiting for one; another mode is still priced")
    void freeOfCostBookingNeedsNoRate() {
        freeOfCostMode("foc");
        priceIs(noRate());
        assertThat(service.create(withCustomer(command(), UUID.randomUUID())).isRatePending()).isFalse();
        assertNothingCharged(lastSavedCharge());

        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(false));
        priceIs(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        service.create(command());
        assertThat(lastSavedCharge().getNetAmount()).isPositive();
    }

    @Test
    @DisplayName("FOC: an edit makes the saved charge 0, also a price that is otherwise kept; a Rate/KG or proforma charge is refused")
    void freeOfCostEditIsZero() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().freight(new BigDecimal("400"))
                .otherCharges(BigDecimal.TEN).gstAmount(new BigDecimal("72")).netAmount(new BigDecimal("482"))
                .finalAmountReason("typed before").systemNetAmount(new BigDecimal("500")).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setStatus(ShipmentStatus.BOOKED);
        freeOfCostMode("FOC");

        service.update(s.getId(), updateCommand(s.getVersion()));
        assertNothingCharged(stored);
        assertThat(stored.getFinalAmountReason()).isNull();
        service.update(s.getId(), updateCommand(s.getVersion()));   // saved again: still 0
        assertNothingCharged(stored);

        stored.setFreight(new BigDecimal("400"));
        stored.setNetAmount(new BigDecimal("400"));
        s.setLegacyOrderId("77");   // imported: its price is kept
        service.update(s.getId(), updateCommand(s.getVersion()));
        assertNothingCharged(stored);

        assertThatThrownBy(() -> service.updateRatePerKg(s.getId(), s.getVersion(), BigDecimal.TEN))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("free of cost");
        assertThatThrownBy(() -> service.editFromInvoice(s.getId(), "PF/12", chargesEdit(new ShipmentService.InvoiceCharges(
                new BigDecimal("100"), null, null, null, null, null, null, null), "charge it")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("free of cost");
    }

    @Test
    @DisplayName("a paid booking changed to FOC gets its wallet money back")
    void paidToFreeOfCostRefundsTheWallet() {
        UUID foc = UUID.randomUUID();
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        s.setPaymentModeId(foc);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(new BigDecimal("150.00")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(foc)).thenReturn(paymentMode(true));   // what it was: PAID
        freeOfCostMode("FOC");                                                  // what the edit asks for

        service.update(s.getId(), updateCommand(0L));

        assertNothingCharged(stored);
        verify(walletService).refundBookingDebit(any());
        verify(walletService, never()).debitForBooking(any());
    }

    @Test
    @DisplayName("without a rate: an edit keeps a waiting booking waiting and prices it once the rate exists; a priced one is refused")
    void editWithoutARate() {
        Shipment s = creditBooking(UUID.randomUUID(), com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .netAmount(BigDecimal.ZERO).build());
        s.setStatus(ShipmentStatus.BOOKED);
        priceIs(noRate());
        assertThatThrownBy(() -> service.update(s.getId(), updateCommand(0L)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(NO_RATE);

        s.setRatePending(true);
        assertThat(service.update(s.getId(), updateCommand(s.getVersion())).isRatePending()).isTrue();

        priceIs(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        assertThat(service.update(s.getId(), updateCommand(s.getVersion())).isRatePending()).isFalse();
    }

    @Test
    @DisplayName("without a rate: recalculate skips it until the rate exists, then prices it even at the same total")
    void recalculatePricesAWaitingBooking() {
        Shipment s = creditBooking(UUID.randomUUID(), com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .netAmount(BigDecimal.ZERO).otherCharges(BigDecimal.ZERO).build());
        s.setRatePending(true);
        priceIs(noRate());
        var waiting = service.recalculateCreditCharges(s.getId(), true, "Rate set up");
        assertThat(waiting.outcome()).isEqualTo(ShipmentService.ChargeRecalculation.SKIPPED);
        assertThat(waiting.message()).contains("No rate set up yet").contains(NO_RATE);
        assertThat(s.isRatePending()).isTrue();

        priceIs(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));
        BigDecimal net = service.recalculateCreditCharges(s.getId(), false, null).newNet();
        assertThat(s.isRatePending()).as("a preview changes nothing").isTrue();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(
                com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(net).otherCharges(BigDecimal.ZERO).build()));
        assertThat(service.recalculateCreditCharges(s.getId(), true, "Rate set up").outcome())
                .isEqualTo(ShipmentService.ChargeRecalculation.CHANGED);
        assertThat(s.isRatePending()).isFalse();
    }

    @Test
    @DisplayName("without a rate: an admin's Rate/KG prices the booking")
    void ratePerKgPricesAWaitingBooking() {
        var stored = com.courier.modules.shipment.domain.ShipmentCharge.builder().netAmount(BigDecimal.ZERO)
                .otherCharges(BigDecimal.ZERO).odaCharge(BigDecimal.ZERO).toPayCharge(BigDecimal.ZERO).build();
        Shipment s = creditBooking(UUID.randomUUID(), stored);
        s.setStatus(ShipmentStatus.BOOKED);
        s.setRatePending(true);
        priceIs(noRate());

        service.updateRatePerKg(s.getId(), s.getVersion(), new BigDecimal("40"));

        assertThat(stored.getFreight()).isEqualByComparingTo("200");
        assertThat(s.isRatePending()).isFalse();
    }

    // ------------------------------------------------------------- Cash or Online at deliver

    private static final String NOT_RECEIVED = "Payment not received yet. Wait for the customer's payment or take cash.";
    private static final String PART_PAID = "₹420.00 already paid online. The customer must pay the remaining ₹30.00 on the new QR.";

    private static ShipmentService.DeliverCommand deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method mode) {
        return new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null, null, null, null, null, null,
                null, null, mode);
    }

    /** A delivery person's TO_PAY (or the given mode) shipment out for delivery, with an app POD and this net charge. */
    private Shipment readyToDeliver(PaymentMode mode, String net) {
        signedIn(Roles.DELIVERY_PERSON);
        Shipment s = existingShipment(ShipmentStatus.OUT_FOR_DELIVERY);
        outForDelivery(s, CALLER);
        latestPod(s, com.courier.modules.pod.domain.PodVerificationStatus.PENDING, true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(mode);
        var c = com.courier.modules.shipment.domain.ShipmentCharge.builder().shipmentId(s.getId())
                .freight(new BigDecimal(net)).otherCharges(BigDecimal.ZERO).gstAmount(BigDecimal.ZERO)
                .netAmount(new BigDecimal(net)).build();
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(c));
        return s;
    }

    private static PaymentMode codMode() {
        PaymentMode m = new PaymentMode();
        m.setCode("COD");
        m.setCollectAtDelivery(true);
        m.setCashOnDelivery(true);
        return m;
    }

    /** The shipment's online collection on QR qr_1, with Razorpay reporting {@code captured} as captured on it. */
    private com.courier.modules.shipment.domain.DeliveryCollection onlineRow(Shipment s, boolean paid, String captured) {
        var c = new com.courier.modules.shipment.domain.DeliveryCollection();
        c.setShipmentId(s.getId());
        c.setShipmentNumber(s.getShipmentNumber());
        c.setBranchId(DELIVERY_BRANCH);
        c.setMethod(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE);
        c.setStatus(paid ? com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID
                : com.courier.modules.shipment.domain.DeliveryCollection.Status.PENDING);
        c.setAmount(new BigDecimal(captured));
        c.setGatewayQrId("qr_1");
        if (paid) {
            c.setPaidAmount(new BigDecimal(captured));
            c.setGatewayPaymentId("pay_1");
            c.setPaidAt(java.time.Instant.now());
        }
        when(deliveryCollections.findByShipmentWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(c));
        when(collectionGateway.fetchQrPayments("qr_1")).thenReturn(paid
                ? List.of(new com.courier.modules.finance.application.payment.PaymentGatewayPort.GatewayPayment(
                        "RAZORPAY", "pay_1", null, new BigDecimal(captured), "INR", true))
                : List.of());
        return c;
    }

    @Test
    @DisplayName("Online asked but the QR is not paid: refused, and the shipment stays out for delivery")
    void onlineRefusedWhenNotPaid() {
        Shipment s = readyToDeliver(paymentMode(false), "420.00");
        onlineRow(s, false, "420.00");

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_RECEIVED);

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.Delivered.class));
    }

    @Test
    @DisplayName("no collection mode on a To-Pay shipment is cash: row CASH / PAID 420, no credit-back")
    void missingModeIsCash() {
        Shipment s = readyToDeliver(paymentMode(false), "420.00");

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);

        var row = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.DeliveryCollection.class);
        verify(deliveryCollections).save(row.capture());
        assertThat(row.getValue().getMethod()).isEqualTo(com.courier.modules.shipment.domain.DeliveryCollection.Method.CASH);
        assertThat(row.getValue().getStatus()).isEqualTo(com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID);
        assertThat(row.getValue().getAmount()).isEqualByComparingTo("420.00");
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayPaidOnline.class));
    }

    @Test
    @DisplayName("a row paid online wins over a missing mode: recorded Online")
    void paidOnlineRowWinsOverMissingMode() {
        Shipment s = readyToDeliver(paymentMode(false), "420.00");
        var row = onlineRow(s, true, "420.00");

        assertThat(service.deliver(s.getId(), deliverCmd()).getStatus()).isEqualTo(ShipmentStatus.DELIVERED);

        assertThat(row.getMethod()).isEqualTo(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE);
        assertThat(row.getStatus()).isEqualTo(com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID);
        verify(eventPublisher).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayPaidOnline.class));
    }

    @Test
    @DisplayName("a row paid online whose due later rose: refused with what is still to pay, never recorded as cash")
    void paidOnlineButDueRoseRefusesCash() {
        Shipment s = readyToDeliver(paymentMode(false), "450.00");
        var row = onlineRow(s, true, "420.00");

        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.CASH)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(PART_PAID);
        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd()))
                .isInstanceOf(BusinessRuleException.class).hasMessage(PART_PAID);
        assertThatThrownBy(() -> service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(PART_PAID);

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(row.getMethod()).isEqualTo(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE);
    }

    @Test
    @DisplayName("COD paid online: no branch debit, the customer is still paid their COD amount")
    void codOnlineSkipsBranchDebit() {
        Shipment s = readyToDeliver(codMode(), "118.00");
        UUID customer = UUID.randomUUID();
        s.setBusinessCustomerId(customer);
        s.setCodAmount(new BigDecimal("3500.00"));
        onlineRow(s, true, "3500.00");

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE));

        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class));
        var credit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedForCustomer.class);
        verify(eventPublisher).publishEvent(credit.capture());
        assertThat(credit.getValue().customerId()).isEqualTo(customer);
        assertThat(credit.getValue().amount()).isEqualByComparingTo("3500.00");
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayPaidOnline.class));
    }

    @Test
    @DisplayName("a credit shipment's amount collected in cash: charged to the delivery branch, paid to the customer")
    void creditCollectionInCash() {
        Shipment s = readyToDeliver(creditMode(), "118.00");
        UUID customer = UUID.randomUUID();
        s.setBusinessCustomerId(customer);
        s.setCodAmount(new BigDecimal("3500.00"));

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.CASH));

        var debit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class);
        verify(eventPublisher).publishEvent(debit.capture());
        assertThat(debit.getValue().netAmount()).isEqualByComparingTo("3500.00");
        var credit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedForCustomer.class);
        verify(eventPublisher).publishEvent(credit.capture());
        assertThat(credit.getValue().customerId()).isEqualTo(customer);
        assertThat(credit.getValue().amount()).isEqualByComparingTo("3500.00");
    }

    @Test
    @DisplayName("a credit shipment's amount paid online: no branch debit, no To-Pay credit back, the customer is paid")
    void creditCollectionOnline() {
        Shipment s = readyToDeliver(creditMode(), "118.00");
        s.setBusinessCustomerId(UUID.randomUUID());
        s.setCodAmount(new BigDecimal("3500.00"));
        onlineRow(s, true, "3500.00");

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE));

        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class));
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayPaidOnline.class));
        verify(eventPublisher).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedForCustomer.class));
    }

    @Test
    @DisplayName("an ordinary credit shipment collects nothing at delivery")
    void creditWithoutCollection() {
        Shipment s = readyToDeliver(creditMode(), "118.00");
        s.setBusinessCustomerId(UUID.randomUUID());

        service.deliver(s.getId(), deliverCmd());

        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class));
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedForCustomer.class));
    }

    @Test
    @DisplayName("COD in cash still debits the delivery branch")
    void codCashStillDebitsBranch() {
        Shipment s = readyToDeliver(codMode(), "118.00");

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.CASH));

        var debit = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class);
        verify(eventPublisher).publishEvent(debit.capture());
        assertThat(debit.getValue().netAmount()).isEqualByComparingTo("118.00");
    }

    @Test
    @DisplayName("To-Pay paid online: the delivery branch's in-scan debit is credited back (event published)")
    void toPayOnlinePublishesCreditBack() {
        Shipment s = readyToDeliver(paymentMode(false), "420.00");
        onlineRow(s, true, "420.00");

        service.deliver(s.getId(), deliverCmd(com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE));

        var event = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.application.event.ShipmentEvent.ToPayPaidOnline.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().shipmentId()).isEqualTo(s.getId());
        assertThat(event.getValue().companyId()).isEqualTo(COMPANY);
        assertThat(event.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(event.getValue().shipmentNumber()).isEqualTo(s.getShipmentNumber());
        verify(eventPublisher, never()).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.CodCollectedAtDelivery.class));
    }
}
