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
import com.courier.modules.international.domain.IntlEnums.Status;
import com.courier.modules.international.domain.IntlShipment;
import com.courier.modules.international.domain.IntlShipmentPackage;
import com.courier.modules.international.domain.IntlShipmentPackageRepository;
import com.courier.modules.international.domain.IntlShipmentRepository;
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
    @Mock private IntlShipmentRepository shipments;
    @Mock private IntlShipmentPackageRepository packages;
    @Mock private CustomerRepository customers;
    @Mock private BranchDirectoryPort branchDirectory;

    private InternationalBookingService service;
    private IntlCourier dhl;

    @BeforeEach
    void setUp() {
        service = new InternationalBookingService(couriers, shipments, packages, customers,
                new FinanceBranchScope(branchDirectory), CLOCK);
        CompanyContext.setCompanyId(COMPANY);
        when(branchDirectory.branchOfUser(OPERATOR, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(branchDirectory.findBranch(any(), eq(COMPANY))).thenAnswer(i -> Optional.of(
                new BranchDirectoryPort.BranchRef(i.getArgument(0), COMPANY, "B", "Branch", true)));
        dhl = IntlCourier.builder().name("DHL").forwarder("DHL Express").fuelSurchargePercent(new BigDecimal("18.50")).active(true).build();
        dhl.setCompanyId(COMPANY);
        when(couriers.findById(dhl.getId())).thenReturn(Optional.of(dhl));
        when(shipments.save(any(IntlShipment.class))).thenAnswer(i -> i.getArgument(0));
        when(packages.saveAll(anyList())).thenAnswer(i -> i.getArgument(0));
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
                "United Kingdom", "+44 20 7946 0000", "john@example.com", lines, charges, payBy, null);
    }

    private static Charges charges(String freight, String other, String cgst, String sgst, String igst) {
        return new Charges(new BigDecimal(freight), null, null, null, null, other == null ? null : new BigDecimal(other),
                cgst == null ? null : new BigDecimal(cgst), sgst == null ? null : new BigDecimal(sgst),
                igst == null ? null : new BigDecimal(igst));
    }

    @Test
    @DisplayName("book: totals, fuel from the courier master, weights and the operator's branch")
    void books() {
        List<PackageLine> lines = List.of(
                new PackageLine(2, new BigDecimal("3.5"), null, null, null, null),
                new PackageLine(1, new BigDecimal("1"), new BigDecimal("40"), new BigDecimal("30"), new BigDecimal("20"), null));

        var b = service.book(command(" awb 123 ", BillType.CASH, PayBy.CASH, null, lines, charges("1000", "200", "126.66", "126.66", null)));

        IntlShipment s = b.shipment();
        assertThat(s.getAwbNo()).isEqualTo("AWB123");
        assertThat(s.getBranchId()).isEqualTo(BRANCH);
        assertThat(s.getBookingDate()).isEqualTo(TODAY);
        assertThat(s.getCourierName()).isEqualTo("DHL");
        assertThat(s.getForwarder()).isEqualTo("DHL Express");
        assertThat(s.getTotalCharge()).isEqualByComparingTo("1200.00");
        assertThat(s.getFuelPercent()).isEqualByComparingTo("18.50");
        assertThat(s.getFuelAmount()).isEqualByComparingTo("222.00");
        assertThat(s.getSubTotal()).isEqualByComparingTo("1422.00");
        assertThat(s.getGrandTotal()).isEqualByComparingTo("1675.32");
        assertThat(s.getTotalBoxes()).isEqualTo(3);
        assertThat(s.getActualWeight()).isEqualByComparingTo("8.000");
        // row 2: 40x30x20/5000 = 4.8 kg volumetric > 1 kg actual
        assertThat(s.getChargeableWeight()).isEqualByComparingTo("11.800");
        assertThat(s.getStatus()).isEqualTo(Status.BOOKED);
        assertThat(s.getKycNumber()).isEqualTo("1234 5678 9012");
        assertThat(b.packages()).extracting(IntlShipmentPackage::getLineNo).containsExactly(1, 2);
        assertThat(b.packages()).allMatch(p -> s.getId().equals(p.getIntlShipmentId()));
    }

    @Test
    @DisplayName("book: a typed chargeable weight above the actual is kept")
    void typedChargeable() {
        var b = service.book(command("AWB9", BillType.CASH, PayBy.UPI, null,
                List.of(new PackageLine(1, new BigDecimal("0.3"), null, null, null, new BigDecimal("0.5"))),
                charges("900", null, null, null, "162")));
        assertThat(b.shipment().getChargeableWeight()).isEqualByComparingTo("0.500");
        assertThat(b.shipment().getGrandTotal()).isEqualByComparingTo("1228.50");
    }

    @Test
    @DisplayName("book: the airway number must be new")
    void duplicateAwb() {
        when(shipments.awbTaken(COMPANY, "AWB123")).thenReturn(true);
        assertThatThrownBy(() -> service.book(command("AWB123", BillType.CASH, PayBy.CASH, null,
                List.of(new PackageLine(1, BigDecimal.ONE, null, null, null, null)), charges("100", null, null, null, null))))
                .isInstanceOf(DuplicateResourceException.class);
        verify(shipments, never()).save(any());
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
                one, c.charges(), PayBy.CASH, null);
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
                c.packages(), c.charges(), PayBy.CASH, null);
        assertThatThrownBy(() -> service.book(other)).isInstanceOf(ResourceNotFoundException.class);

        IntlShipment theirs = new IntlShipment();
        theirs.setCompanyId(COMPANY);
        theirs.setBranchId(OTHER_BRANCH);
        when(shipments.findWithinCompany(COMPANY, theirs.getId())).thenReturn(Optional.of(theirs));
        assertThatThrownBy(() -> service.get(theirs.getId())).isInstanceOf(ResourceNotFoundException.class);

        signedInAs(ADMIN, "COMPANY_ADMIN");
        assertThat(service.get(theirs.getId()).shipment()).isSameAs(theirs);
    }

    @Test
    @DisplayName("cancel needs a reason and only once")
    void cancel() {
        IntlShipment s = new IntlShipment();
        s.setCompanyId(COMPANY);
        s.setBranchId(BRANCH);
        s.setStatus(Status.BOOKED);
        when(shipments.findWithinCompany(COMPANY, s.getId())).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.cancel(s.getId(), " ")).hasMessageContaining("reason");
        service.cancel(s.getId(), "Customer changed mind");
        assertThat(s.getStatus()).isEqualTo(Status.CANCELLED);
        assertThat(s.getCancelledBy()).isEqualTo(OPERATOR);
        assertThatThrownBy(() -> service.cancel(s.getId(), "again")).hasMessageContaining("already");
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
}
