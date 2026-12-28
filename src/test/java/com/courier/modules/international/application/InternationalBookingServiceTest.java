package com.courier.modules.international.application;

import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.finance.application.FinanceBranchScope;
import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.international.application.InternationalBookingService.BookCommand;
import com.courier.modules.international.application.InternationalBookingService.Charges;
import com.courier.modules.international.application.InternationalBookingService.CourierCommand;
import com.courier.modules.international.application.InternationalBookingService.PackageLine;
import com.courier.modules.international.domain.IntlCourier;
import com.courier.modules.international.domain.IntlCourierRepository;
import com.courier.modules.international.domain.IntlEnums.BillType;
import com.courier.modules.international.domain.IntlEnums.Direction;
import com.courier.modules.international.domain.IntlEnums.KycType;
import com.courier.modules.international.domain.IntlEnums.PayBy;
import com.courier.modules.international.domain.IntlEnums.Product;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.BookedVia;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InternationalBookingServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final UUID OPERATOR = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();
    /** 2026-12-10 11:30 IST. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T06:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    @Mock private IntlCourierRepository couriers;
    @Mock private ShipmentService shipmentService;
    @Mock private ShipmentRepository shipments;
    @Mock private ShipmentChargeRepository charges;
    @Mock private ShipmentItemRepository items;
    @Mock private CustomerRepository customers;
    @Mock private BranchDirectoryPort branchDirectory;

    private InternationalBookingService service;
    private IntlCourier dhl;

    @BeforeEach
    void setUp() {
        service = new InternationalBookingService(couriers, shipmentService, shipments, charges, items, customers,
                new FinanceBranchScope(branchDirectory), CLOCK);
        CompanyContext.setCompanyId(COMPANY);
        when(branchDirectory.branchOfUser(OPERATOR, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(branchDirectory.findBranch(any(), eq(COMPANY))).thenAnswer(i -> Optional.of(
                new BranchDirectoryPort.BranchRef(i.getArgument(0), COMPANY, "B", "Branch", true)));
        dhl = IntlCourier.builder().name("DHL").forwarder("DHL Express").fuelSurchargePercent(new BigDecimal("18.50")).active(true).build();
        dhl.setCompanyId(COMPANY);
        when(couriers.findById(dhl.getId())).thenReturn(Optional.of(dhl));
        when(shipmentService.createInternational(any(), any(), anyList(), anyBoolean(), any())).thenAnswer(i -> i.getArgument(0));
        when(shipmentService.cancel(any(), any())).thenAnswer(i -> {
            Shipment s = shipments.findByIdWithinCompany(i.getArgument(0), COMPANY).orElseThrow();
            s.setStatus(ShipmentStatus.CANCELLED);
            return s;
        });
        when(items.findAllByShipmentIdWithinCompany(any(), any())).thenReturn(List.of());
        when(charges.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(couriers.save(any(IntlCourier.class))).thenAnswer(i -> i.getArgument(0));
        signedInAs(OPERATOR, "BOOKING_OPERATOR");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signedInAs(UUID userId, String... roles) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, COMPANY, "u@test", Set.of(roles), Set.of(), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private BookCommand command(String awb, BillType bill, PayBy payBy, UUID customer, List<PackageLine> lines, Charges charges) {
        return new BookCommand(null, null, Direction.EXPORT, bill, Product.NON_DOCUMENT, dhl.getId(), awb, "FW1", "Clothes",
                customer, "Ravi Shah", "9876543210", "12 MG Road, Pune", "411001", "Maharashtra", "Pune",
                KycType.AADHAAR, "1234 5678 9012", "John Smith", null, "1 High St", "London", "SW1A 1AA", "GB",
                "United Kingdom", "+44 20 7946 0000", "john@example.com", lines, charges, payBy, null, new BigDecimal("5000"));
    }

    private static Charges charges(String freight, String other, String cgst, String sgst, String igst) {
        return new Charges(new BigDecimal(freight), null, null, null, null, other == null ? null : new BigDecimal(other),
                cgst == null ? null : new BigDecimal(cgst), sgst == null ? null : new BigDecimal(sgst),
                igst == null ? null : new BigDecimal(igst));
    }

    @Test
    @DisplayName("book: a shipment booked via INTERNATIONAL with totals, fuel from the courier master, weights and the operator's branch")
    void books() {
        List<PackageLine> lines = List.of(
                new PackageLine(2, new BigDecimal("3.5"), null, null, null, null),
                new PackageLine(1, new BigDecimal("1"), new BigDecimal("40"), new BigDecimal("30"), new BigDecimal("20"), null));

        var b = service.book(command(" awb 123 ", BillType.CASH, PayBy.CASH, null, lines, charges("1000", "200", "126.66", "126.66", null)));

        Shipment s = b.shipment();
        assertThat(s.getShipmentNumber()).isEqualTo("AWB123");
        assertThat(s.getBookingBranchId()).isEqualTo(BRANCH);
        assertThat(s.getBookingDate()).isEqualTo(TODAY);
        assertThat(s.getIntlCourierName()).isEqualTo("DHL");
        assertThat(s.getIntlForwarder()).isEqualTo("DHL Express");
        assertThat(s.getIntlDirection()).isEqualTo("EXPORT");
        assertThat(s.getIntlPayBy()).isEqualTo("CASH");
        assertThat(s.getShipmentType()).isEqualTo(ShipmentType.NON_DOCUMENT);
        assertThat(s.getForwarderNumber()).isEqualTo("FW1");
        assertThat(s.getPickupPincode()).isEqualTo("411001");
        assertThat(s.getDeliveryPincode()).isEqualTo("SW1A 1AA");
        assertThat(s.getToCity()).isEqualTo("London, United Kingdom");
        assertThat(s.getDestinationCountryCode()).isEqualTo("GB");
        ShipmentCharge c = b.charge();
        assertThat(c.getFreight()).isEqualByComparingTo("1000.00");
        assertThat(c.getOtherCharges()).isEqualByComparingTo("200.00");
        assertThat(c.getIntlFuelPercent()).isEqualByComparingTo("18.50");
        assertThat(c.getFuelCharge()).isEqualByComparingTo("222.00");
        assertThat(c.getGstAmount()).isEqualByComparingTo("253.32");
        assertThat(c.getNetAmount()).isEqualByComparingTo("1675.32");
        assertThat(s.getDeclaredValue()).isEqualByComparingTo("5000.00");
        assertThat(s.getSenderContact()).isEqualTo("9876543210");
        assertThat(s.getRemarks()).isEqualTo("Clothes");
        assertThat(s.getNumberOfPackages()).isEqualTo(3);
        assertThat(s.getActualWeight()).isEqualByComparingTo("8.000");
        // row 2: 40x30x20/5000 = 4.8 kg volumetric > 1 kg actual; 7 + 4.8 = 11.8, rounded up
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("12");
        assertThat(s.getKycNumber()).isEqualTo("1234 5678 9012");
        assertThat(b.boxes()).extracting(InternationalBookingService.Box::lineNo).containsExactly(1, 2);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<ShipmentItem>> rows = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(shipmentService).createInternational(eq(s), eq(c), rows.capture(), eq(false), any());
        assertThat(rows.getValue()).extracting(ShipmentItem::getQuantity).containsExactly(2, 1);
        assertThat(rows.getValue()).extracting(ShipmentItem::getWeight).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("7.000"), new BigDecimal("1.000"));
    }

    @Test
    @DisplayName("book: a typed chargeable weight above the actual is kept; a credit bill asks for the credit payment mode")
    void typedChargeable() {
        UUID customer = UUID.randomUUID();
        when(customers.findByIdWithinCompany(customer, COMPANY)).thenReturn(Optional.of(org.mockito.Mockito.mock(
                com.courier.modules.customer.domain.Customer.class)));
        var b = service.book(command("AWB9", BillType.CREDIT, PayBy.CREDIT, customer,
                List.of(new PackageLine(1, new BigDecimal("0.3"), null, null, null, new BigDecimal("0.5"))),
                charges("900", null, null, null, "162")));
        assertThat(b.shipment().getChargeableWeight()).isEqualByComparingTo("1");
        assertThat(b.charge().getNetAmount()).isEqualByComparingTo("1228.50");
        verify(shipmentService).createInternational(any(), any(), anyList(), eq(true), any());
    }

    @Test
    @DisplayName("book: the airway number must not be any shipment's number")
    void duplicateAwb() {
        when(shipments.existsByCompanyIdAndTrackingNumber(COMPANY, "AWB123")).thenReturn(true);
        assertThatThrownBy(() -> service.book(command("AWB123", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("100", null, null, null, null))))
                .isInstanceOf(DuplicateResourceException.class);
        verify(shipmentService, never()).createInternational(any(), any(), anyList(), anyBoolean(), any());
    }

    @Test
    @DisplayName("book: credit needs a customer and pay-by credit; cash cannot be paid by credit")
    void billTypeRules() {
        List<PackageLine> one = List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null));
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CREDIT, PayBy.CREDIT, null, one, charges("100", null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("customer");
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CREDIT, null, one, charges("100", null, null, null, null))))
                .isInstanceOf(BusinessRuleException.class);
        UUID stranger = UUID.randomUUID();
        when(customers.findByIdWithinCompany(stranger, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CREDIT, PayBy.CREDIT, stranger, one, charges("100", null, null, null, null))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("book: rows need boxes and weight; dimensions all or none; some charge > 0")
    void rowAndChargeRules() {
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CASH, null, List.of(), charges("100", null, null, null, null))))
                .hasMessageContaining("box row");
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, new BigDecimal("10"), null, null, null)), charges("100", null, null, null, null))))
                .hasMessageContaining("length, width and height");
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("0", null, "5", null, null))))
                .hasMessageContaining("freight");
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("100", "-1", null, null, null))))
                .hasMessageContaining("negative");
    }

    @Test
    @DisplayName("book: an inactive courier or a future date is refused")
    void courierAndDate() {
        dhl.setActive(false);
        List<PackageLine> one = List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null));
        assertThatThrownBy(() -> service.book(command("AWB1", BillType.CASH, PayBy.CASH, null, one, charges("100", null, null, null, null))))
                .hasMessageContaining("inactive");
        dhl.setActive(true);
        BookCommand c = command("AWB1", BillType.CASH, PayBy.CASH, null, one, charges("100", null, null, null, null));
        BookCommand future = new BookCommand(null, TODAY.plusDays(1), c.direction(), c.billType(), c.product(), c.courierId(),
                c.awbNo(), null, null, null, c.consignerName(), c.consignerContact(), c.consignerAddress(), null, null, null,
                null, null, c.consigneeName(), null, c.consigneeAddress(), null, null, "US", "United States", null, null,
                one, c.charges(), PayBy.CASH, null, null);
        assertThatThrownBy(() -> service.book(future)).hasMessageContaining("future");
    }

    @Test
    @DisplayName("an operator cannot book for another branch, or read another branch's booking")
    void branchScope() {
        BookCommand c = command("AWB1", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("100", null, null, null, null));
        BookCommand other = new BookCommand(OTHER_BRANCH, null, c.direction(), c.billType(), c.product(), c.courierId(),
                c.awbNo(), null, null, null, c.consignerName(), c.consignerContact(), c.consignerAddress(), null, null, null,
                null, null, c.consigneeName(), null, c.consigneeAddress(), null, null, "GB", "United Kingdom", null, null,
                c.packages(), c.charges(), PayBy.CASH, null, null);
        assertThatThrownBy(() -> service.book(other)).isInstanceOf(ResourceNotFoundException.class);

        Shipment theirs = intlShipment(OTHER_BRANCH);
        assertThatThrownBy(() -> service.get(theirs.getId())).isInstanceOf(ResourceNotFoundException.class);

        signedInAs(ADMIN, "COMPANY_ADMIN");
        assertThat(service.get(theirs.getId()).shipment()).isSameAs(theirs);

        Shipment domestic = intlShipment(BRANCH);
        domestic.setBookedVia(BookedVia.CASH);
        assertThatThrownBy(() -> service.get(domestic.getId())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("cancel needs a reason and only once; it cancels the shipment")
    void cancel() {
        Shipment s = intlShipment(BRANCH);
        assertThatThrownBy(() -> service.cancel(s.getId(), " ")).hasMessageContaining("reason");
        service.cancel(s.getId(), "Customer changed mind");
        verify(shipmentService).cancel(s.getId(), "Customer changed mind");
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThatThrownBy(() -> service.cancel(s.getId(), "again")).hasMessageContaining("already");
    }

    @Test
    @DisplayName("edit: number and branch stay; the same courier keeps the booked fuel % even when inactive, another brings its own")
    void edit() {
        Shipment s = intlShipment(BRANCH);
        s.setBookingDate(LocalDate.of(2026, 12, 5));
        s.setIntlCourierId(dhl.getId());
        s.setIntlCourierName("DHL");
        dhl.setActive(false);
        ShipmentCharge booked = ShipmentCharge.builder().build();
        booked.setIntlFuelPercent(new BigDecimal("10.00"));
        when(charges.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(booked));
        when(shipmentService.updateInternational(any(), any(), any(), any(), anyList(), anyBoolean())).thenReturn(s);
        List<PackageLine> lines = List.of(new PackageLine(1, new BigDecimal("2"), null, null, null, null));
        BookCommand c = command(s.getShipmentNumber(), BillType.CASH, PayBy.CASH, null, lines, charges("1000", null, null, null, null));

        var b = service.update(s.getId(), 3L, c);

        assertThat(b.charge().getNetAmount()).isEqualByComparingTo("1100.00");
        var next = org.mockito.ArgumentCaptor.forClass(Shipment.class);
        verify(shipmentService).updateInternational(eq(s.getId()), eq(3L), next.capture(), eq(b.charge()), anyList(), eq(false));
        assertThat(next.getValue().getReceiverName()).isEqualTo("John Smith");
        assertThat(next.getValue().getBookingDate()).isEqualTo(LocalDate.of(2026, 12, 5));

        s.setIntlCourierId(UUID.randomUUID());
        assertThatThrownBy(() -> service.update(s.getId(), 3L, c)).hasMessageContaining("inactive");
        dhl.setActive(true);
        assertThat(service.update(s.getId(), 3L, c).charge().getNetAmount()).isEqualByComparingTo("1185.00");
    }

    @Test
    @DisplayName("edit: refused with another number, for another branch's booking and once it has left BOOKED")
    void editRefused() {
        Shipment s = intlShipment(BRANCH);
        List<PackageLine> lines = List.of(new PackageLine(1, new BigDecimal("2"), null, null, null, null));
        BookCommand c = command(s.getShipmentNumber(), BillType.CASH, PayBy.CASH, null, lines, charges("1000", null, null, null, null));
        assertThatThrownBy(() -> service.update(s.getId(), null, command("OTHER1", BillType.CASH, PayBy.CASH, null, lines,
                charges("1000", null, null, null, null)))).hasMessageContaining("airway number cannot be changed");
        Shipment theirs = intlShipment(OTHER_BRANCH);
        assertThatThrownBy(() -> service.update(theirs.getId(), null, c)).isInstanceOf(ResourceNotFoundException.class);
        s.setStatus(ShipmentStatus.MANIFEST_CREATED);
        assertThatThrownBy(() -> service.update(s.getId(), null, c)).hasMessageContaining("only be edited while BOOKED");
        verify(shipmentService, never()).updateInternational(any(), any(), any(), any(), anyList(), anyBoolean());
    }

    private Shipment intlShipment(UUID branch) {
        Shipment s = Shipment.builder().shipmentNumber("AWB" + branch.hashCode()).bookingBranchId(branch)
                .bookedVia(BookedVia.INTERNATIONAL).status(ShipmentStatus.BOOKED).build();
        s.setCompanyId(COMPANY);
        when(shipments.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    @DisplayName("courier master: unique name, fuel 0..100")
    void courierMaster() {
        signedInAs(ADMIN, "COMPANY_ADMIN");
        IntlCourier c = service.createCourier(new CourierCommand(" FedEx ", " FedEx Intl ", new BigDecimal("12.5"), null));
        assertThat(c.getName()).isEqualTo("FedEx");
        assertThat(c.getForwarder()).isEqualTo("FedEx Intl");
        assertThat(c.getFuelSurchargePercent()).isEqualByComparingTo("12.50");
        assertThat(c.isActive()).isTrue();
        assertThatThrownBy(() -> service.createCourier(new CourierCommand("UPS", null, new BigDecimal("101"), null)))
                .hasMessageContaining("between 0 and 100");
        when(couriers.nameTaken(COMPANY, "DHL", null)).thenReturn(true);
        assertThatThrownBy(() -> service.createCourier(new CourierCommand("DHL", null, null, null)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    /** The fixture booking with one field changed (by record component name). */
    private BookCommand with(String field, Object value) {
        BookCommand c = command("AWB77", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("100", null, null, null, null));
        var parts = c.getClass().getRecordComponents();
        Object[] args = new Object[parts.length];
        Class<?>[] types = new Class<?>[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                args[i] = parts[i].getName().equals(field) ? value : parts[i].getAccessor().invoke(c);
            }
            return BookCommand.class.getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("IS027 book: required fields and formats are checked by the service too, with clear messages")
    void fieldRules() {
        assertThatThrownBy(() -> service.book(with("description", " "))).hasMessageContaining("content description");
        assertThatThrownBy(() -> service.book(with("consignerContact", "12345"))).hasMessageContaining("10-digit Indian mobile");
        assertThatThrownBy(() -> service.book(with("consignerPincode", null))).hasMessageContaining("consigner pincode");
        assertThatThrownBy(() -> service.book(with("consignerPincode", "41100"))).hasMessageContaining("6 digits");
        assertThatThrownBy(() -> service.book(with("consignerCity", ""))).hasMessageContaining("consigner city");
        assertThatThrownBy(() -> service.book(with("consigneeCity", null))).hasMessageContaining("consignee city");
        assertThatThrownBy(() -> service.book(with("consigneeZipcode", null))).hasMessageContaining("zip code");
        assertThatThrownBy(() -> service.book(with("consigneeContact", null))).hasMessageContaining("consignee phone");
        assertThatThrownBy(() -> service.book(with("consigneeContact", "+44 123"))).hasMessageContaining("7 to 15 digits");
        assertThatThrownBy(() -> service.book(with("consigneeEmail", "john@example"))).hasMessageContaining("email");
        assertThatThrownBy(() -> service.book(with("kycNumber", "1234"))).hasMessageContaining("Aadhaar");
        assertThatThrownBy(() -> service.book(with("declaredValue", null))).hasMessageContaining("declared value");
        assertThatThrownBy(() -> service.book(with("declaredValue", new BigDecimal("-1")))).hasMessageContaining("declared value");
        verify(shipmentService, never()).createInternational(any(), any(), anyList(), anyBoolean(), any());
    }

    @Test
    @DisplayName("IS027 book: a +91 mobile is kept as its 10 digits; no zip for a country without one; a document needs no declared value")
    void lenientWhereRight() {
        BookCommand c = with("consignerContact", "+91 98765-43210");
        assertThat(service.book(c).shipment().getSenderContact()).isEqualTo("9876543210");

        BookCommand uae = with("countryCode", "AE");
        uae = new BookCommand(uae.branchId(), uae.bookingDate(), uae.direction(), uae.billType(), Product.DOCUMENT,
                uae.courierId(), "AWB78", uae.forwardNo(), uae.description(), uae.customerId(), uae.consignerName(),
                uae.consignerContact(), uae.consignerAddress(), uae.consignerPincode(), uae.consignerState(),
                uae.consignerCity(), KycType.PAN, "abcde1234f", uae.consigneeName(), uae.consigneeCompany(),
                uae.consigneeAddress(), "Dubai", null, "AE", "United Arab Emirates", "+971 4 123 4567", null,
                uae.packages(), uae.charges(), PayBy.UPI, "UTR1", null);
        Shipment s = service.book(uae).shipment();
        assertThat(s.getReceiverZipcode()).isNull();
        assertThat(s.getDeliveryPincode()).isEqualTo("AE");
        assertThat(s.getKycNumber()).isEqualTo("ABCDE1234F");
        // 100 freight + 18.50 % fuel
        assertThat(s.getDeclaredValue()).isEqualByComparingTo("118.50");
    }

    @Test
    @DisplayName("IS027 request: Bean Validation refuses a bad booking with clear messages; the fixture booking is valid")
    void beanValidation() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(with("awbNo", "AWB77"))).isEmpty();
            assertThat(validator.validate(with("consignerContact", "098765 43210"))).isEmpty();

            BookCommand empty = new BookCommand(null, null, null, null, null, null, " ", null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(), null,
                    null, null, null);
            var messages = validator.validate(empty).stream().map(jakarta.validation.ConstraintViolation::getMessage).toList();
            assertThat(messages).contains("Choose the courier.", "Enter the airway number.", "Enter the consigner name.",
                    "Enter the consigner mobile number.", "Enter the consigner address.", "Enter the consigner pincode.",
                    "Enter the consigner city.", "Enter the consignee name.", "Enter the consignee address.",
                    "Enter the consignee city.", "Choose the destination country.", "Enter the consignee phone number.",
                    "Enter the content description.", "Add at least one box row.", "Enter the charges.",
                    "Choose how it is paid.", "Choose document or non-document.");

            assertThat(messagesOf(validator, with("consignerContact", "5876543210"))).contains("Enter a 10-digit Indian mobile number for the consigner.");
            assertThat(messagesOf(validator, with("consignerPincode", "011001"))).contains("The consigner pincode has 6 digits.");
            assertThat(messagesOf(validator, with("consigneeContact", "12345"))).contains("Enter the consignee phone number with 7 to 15 digits.");
            assertThat(messagesOf(validator, with("consigneeContact", "+1 (555) 123-4567 99999"))).isNotEmpty();
            assertThat(messagesOf(validator, with("consigneeEmail", "not-an-email"))).contains("Enter a valid consignee email.");
            assertThat(messagesOf(validator, with("consigneeZipcode", ""))).contains("Enter the consignee zip code (letters, digits, space or dash).");
            assertThat(messagesOf(validator, with("kycNumber", "ABC"))).contains("Enter the KYC number in the right format for its type, or choose the KYC type.");
            assertThat(messagesOf(validator, with("declaredValue", null))).contains("Enter the declared value of a non-document shipment.");
            assertThat(messagesOf(validator, with("packages", List.of(new PackageLine(0, BigDecimal.ZERO, new BigDecimal("-1"), null, null, null)))))
                    .contains("The number of boxes must be 1 or more.", "The weight per box must be more than 0 kg.", "The length must be more than 0 cm.");
            assertThat(messagesOf(validator, with("charges", charges("-5", null, null, null, null)))).contains("The freight cannot be negative.");
        }
    }

    private static List<String> messagesOf(jakarta.validation.Validator validator, BookCommand c) {
        return validator.validate(c).stream().map(jakarta.validation.ConstraintViolation::getMessage).toList();
    }

    @Test
    @DisplayName("IS028 search: a term looks at every date, numbers without spaces, LIKE wildcards literal; no term = the period")
    void searchTerm() {
        when(shipments.searchInternational(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of());

        service.search(null, null, null, "  awb 12_3 ");
        verify(shipments).searchInternational(eq(COMPANY), eq(BRANCH), eq(InternationalBookingService.SEARCH_FROM), eq(TODAY),
                eq("%AWB 12!_3%"), eq("%AWB12!_3%"), eq("AWB 12_3"),
                eq(org.springframework.data.domain.PageRequest.of(0, InternationalBookingService.SEARCH_LIMIT)));

        service.search(null, null, null, "   ");
        verify(shipments).searchInternational(eq(COMPANY), eq(BRANCH), eq(TODAY.minusDays(30)), eq(TODAY),
                eq(null), eq(null), eq(null), eq(org.springframework.data.domain.Pageable.unpaged()));
    }
}
