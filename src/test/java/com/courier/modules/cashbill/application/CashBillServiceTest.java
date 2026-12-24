package com.courier.modules.cashbill.application;

import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillRepository;
import com.courier.modules.cashbill.domain.CashBillShipment;
import com.courier.modules.cashbill.domain.CashBillShipmentRepository;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.BookedVia;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentExpenseRepository;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CashBillServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MODE = UUID.randomUUID();

    private final CashBillRepository bills = mock(CashBillRepository.class);
    private final CashBillShipmentRepository billShipments = mock(CashBillShipmentRepository.class);
    private final ShipmentRepository shipmentRepository = mock(ShipmentRepository.class);
    private final ShipmentService shipments = mock(ShipmentService.class);
    private final ShipmentChargeRepository charges = mock(ShipmentChargeRepository.class);
    private final ShipmentExpenseRepository expenses = mock(ShipmentExpenseRepository.class);
    private final ShipmentPaymentRepository payments = mock(ShipmentPaymentRepository.class);
    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final CustomerBillingService billing = mock(CustomerBillingService.class);
    private final PaymentMode mode = mock(PaymentMode.class);
    private final Query state = mock(Query.class);
    private final Query rate = mock(Query.class);
    private final Query customerRate = mock(Query.class);
    private final Query rounding = mock(Query.class);
    private CashBillService service;
    private List<CashBillShipment> lines = List.of();
    private Shipment shipment;
    private ShipmentCharge charge;

    @BeforeEach
    void setUp() {
        service = new CashBillService(bills, billShipments, shipments, shipmentRepository, charges, expenses, payments, modes, billing, new PricingProperties(), mock(AuditService.class),
                new ObjectMapper());
        EntityManager em = mock(EntityManager.class);
        when(em.createNativeQuery(argThat(q -> q != null && q.contains("master_states")))).thenReturn(state);
        when(em.createNativeQuery(argThat(q -> q != null && q.contains("SELECT gst_percentage")))).thenReturn(rate);
        when(state.setParameter(anyString(), any())).thenReturn(state);
        when(rate.setParameter(anyString(), any())).thenReturn(rate);
        when(state.getResultList()).thenReturn(List.of("Maharashtra"));
        when(rate.getResultList()).thenReturn(List.of(new BigDecimal("18")));
        ReflectionTestUtils.setField(service, "em", em);

        shipment = Shipment.builder().shipmentNumber("708540").senderName("PRIYANKA").senderAddress("PUNE")
                .senderContact("9999999999").pickupPincode("411030").deliveryPincode("413001").paymentModeId(MODE).status(ShipmentStatus.BOOKED).build();
        charge = ShipmentCharge.builder().freight(new BigDecimal("100")).gstAmount(new BigDecimal("18"))
                .netAmount(new BigDecimal("118")).build();
        when(shipments.getById(any())).thenReturn(shipment);
        when(charges.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.of(charge));
        when(mode.getCode()).thenReturn("PAID");
        when(modes.findById(MODE)).thenReturn(Optional.of(mode));
        issuer("27ABCDE1234F1Z5");
        when(em.createNativeQuery(argThat(q -> q != null && q.contains("round_off_rule")))).thenReturn(rounding);
        when(em.createNativeQuery(argThat(q -> q != null && q.contains("customer_gst_percentage")))).thenReturn(customerRate);
        when(customerRate.setParameter(anyString(), any())).thenReturn(customerRate);
        when(rounding.setParameter(anyString(), any())).thenReturn(rounding);
        when(rounding.getResultList()).thenReturn(List.of("NEAREST_ONE"));
        when(bills.lastNo(any(), any())).thenReturn(7);
        when(bills.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(billShipments.saveAllAndFlush(any())).thenAnswer(i -> {
            lines = new ArrayList<>(i.<List<CashBillShipment>>getArgument(0));
            return lines;
        });
        when(billShipments.findByBill(any(), any())).thenAnswer(i -> lines);
        when(shipmentRepository.findByIdWithinCompany(any(), any())).thenReturn(Optional.of(shipment));
        CompanyContext.setCompanyId(COMPANY);
    }

    private void issuer(String gstin) {
        when(billing.issuer()).thenReturn(new CustomerBillingService.Issuer("OCCPL", "Pune", gstin, null, "Maharashtra", "27",
                null, null, null, null, null, null, null, null, "996812", "Courier", List.of()));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private CashBill issue(String gstin) {
        return service.issue(shipment.getId(), new CashBillService.IssueCommand(null, null, gstin, null, null)).bill();
    }

    @Test
    @DisplayName("takes the next CB number and the sender's name; the supply is the destination's state")
    void issues() {
        CashBill b = issue(null);
        assertThat(b.getBillNumber()).matches("CB/\\d{4}-\\d{2}/0007");
        assertThat(b.getCustomerName()).isEqualTo("PRIYANKA");
        assertThat(b.getSupplyStateCode()).isEqualTo("27");
        assertThat(b.getCgstAmount()).isEqualByComparingTo("9");
        assertThat(b.getTotalAmount()).isEqualByComparingTo("118");
    }

    @Test
    @DisplayName("the destination decides CGST + SGST or IGST, not the GSTIN; a wrong GSTIN is refused")
    void gstin() {
        CashBill b = issue(" 24abcde1234f1z5 ");
        assertThat(b.getCustomerGstin()).isEqualTo("24ABCDE1234F1Z5");
        assertThat(b.getSupplyState()).isEqualTo("MAHARASHTRA");
        assertThat(b.getCgstAmount()).isEqualByComparingTo("9");
        assertThat(b.getTotalAmount()).isEqualByComparingTo("118");
        assertThatThrownBy(() -> issue("27ABC")).isInstanceOf(BusinessRuleException.class).hasMessageContaining("GSTIN");
    }

    private CashBill issue(String gstin, Boolean gst) {
        return service.issue(shipment.getId(), new CashBillService.IssueCommand(null, null, gstin, gst, null)).bill();
    }

    @Test
    @DisplayName("GST asked for on a booking charged none: added on top, IGST to another state; the bill is not reported as changed")
    void gstAdded() {
        charge.setGstAmount(BigDecimal.ZERO);
        charge.setNetAmount(new BigDecimal("84"));
        charge.setFreight(new BigDecimal("84"));
        when(state.getResultList()).thenReturn(List.of("Gujarat"));

        CashBillService.State asBooked = service.state(shipment.getId(), null, null);
        assertThat(asBooked.gstCharged()).isFalse();
        assertThat(asBooked.total()).isEqualByComparingTo("84");
        assertThat(asBooked.gstType()).isEqualTo(CashBillService.GstType.IGST);
        assertThat(asBooked.gstPercent()).isEqualByComparingTo("18");
        CashBillService.State with = service.state(shipment.getId(), true, null);
        assertThat(with.igst()).isEqualByComparingTo("15.12");
        assertThat(with.total()).isEqualByComparingTo("99");
        assertThat(with.bookedTotal()).isEqualByComparingTo("84");

        CashBill b = issue(null, true);
        assertThat(b.getIgstAmount()).isEqualByComparingTo("15.12");
        assertThat(b.getSupplyState()).isEqualTo("GUJARAT");
        when(bills.findLive(any(), any())).thenReturn(Optional.of(b));
        assertThat(service.state(shipment.getId(), null, null).current().changed()).isNull();
        charge.setNetAmount(new BigDecimal("90"));
        assertThat(service.state(shipment.getId(), null, null).current().changed()).contains("106.00");
    }

    @Test
    @DisplayName("another rate can be typed for GST that is added, not for GST charged at booking; it stays with the bill")
    void gstPercentTyped() {
        BigDecimal five = new BigDecimal("5");
        assertThat(service.state(shipment.getId(), true, five).notAllowed()).contains("at 18%");
        assertThat(service.state(shipment.getId(), true, new BigDecimal("18.0")).notAllowed()).isNull();

        charge.setGstAmount(BigDecimal.ZERO);
        charge.setNetAmount(new BigDecimal("100"));
        CashBillService.State s = service.state(shipment.getId(), true, five);
        assertThat(s.gstPercent()).isEqualByComparingTo("5");
        assertThat(s.total()).isEqualByComparingTo("105");
        CashBill b = service.issue(shipment.getId(), new CashBillService.IssueCommand(null, null, null, true, five)).bill();
        assertThat(b.getGstPercent()).isEqualByComparingTo("5");
        assertThat(b.getCgstAmount()).isEqualByComparingTo("2.5");
        when(bills.findLive(any(), any())).thenReturn(Optional.of(b));
        assertThat(service.state(shipment.getId(), null, null).current().changed()).isNull();
        for (String wrong : List.of("0", "-5", "40.01", "5.125")) {
            assertThatThrownBy(() -> service.state(shipment.getId(), true, new BigDecimal(wrong)))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 40");
        }
    }

    @Test
    @DisplayName("GST charged at booking cannot be left out; GST cannot be added without a company rate")
    void gstChoiceRefused() {
        assertThatThrownBy(() -> issue(null, false)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("must show it");
        charge.setGstAmount(BigDecimal.ZERO);
        charge.setNetAmount(new BigDecimal("100"));
        assertThat(service.state(shipment.getId(), false, null).notAllowed()).isNull();
        // The company books without GST (0 %): the credit customers' rate is offered.
        when(rate.getResultList()).thenReturn(List.of(BigDecimal.ZERO));
        when(customerRate.getResultList()).thenReturn(List.of(new BigDecimal("18")));
        assertThat(service.state(shipment.getId(), null, null).gstPercent()).isEqualByComparingTo("18");
        assertThat(service.state(shipment.getId(), true, null).total()).isEqualByComparingTo("118");
        when(customerRate.getResultList()).thenReturn(List.of(BigDecimal.ZERO));
        assertThatThrownBy(() -> issue(null, true)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("no GST rate");
    }

    @Test
    @DisplayName("a shipment that has a bill gets the same one back, no new number")
    void sameBillAgain() {
        CashBill live = CashBill.builder().billNumber("CB/2026-27/0001").chargeLines("[]").build();
        when(bills.findLive(any(), any())).thenReturn(Optional.of(live));
        assertThat(issue(null)).isSameAs(live);
        verify(bills, never()).advanceSeries(any(), any());
    }

    @Test
    @DisplayName("refused, and no number used: business customer, not Paid, cancelled, international, Razorpay pending, no company GSTIN")
    void refusals() {
        shipment.setBusinessCustomerId(UUID.randomUUID());
        refused("business customer");
        shipment.setBusinessCustomerId(null);

        when(mode.getCode()).thenReturn("TO_PAY");
        refused("Paid");
        when(mode.getCode()).thenReturn("PAID");

        shipment.setStatus(ShipmentStatus.CANCELLED);
        refused("cancelled");
        shipment.setStatus(ShipmentStatus.BOOKED);

        shipment.setBookedVia(BookedVia.INTERNATIONAL);
        refused("international");
        shipment.setBookedVia(BookedVia.CASH);

        ShipmentPayment p = new ShipmentPayment();
        p.setMethod(ShipmentPayment.Method.RAZORPAY);
        p.setStatus(ShipmentPayment.Status.PENDING);
        when(payments.findByShipmentWithinCompany(any(), any())).thenReturn(Optional.of(p));
        refused("Razorpay");
        p.setStatus(ShipmentPayment.Status.PAID);

        issuer(null);
        refused("no GSTIN");
        charge.setGstAmount(BigDecimal.ZERO);
        charge.setNetAmount(new BigDecimal("100"));
        assertThat(issue(null).getTotalAmount()).isEqualByComparingTo("100");
    }

    private void refused(String why) {
        assertThatThrownBy(() -> issue(null)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(why);
        verify(bills, never()).advanceSeries(any(), any());
    }

    @Test
    @DisplayName("the view says when the booking's charges changed after the bill")
    void changedAfterwards() {
        CashBill b = issue(null);
        when(bills.findLive(any(), any())).thenReturn(Optional.of(b));
        assertThat(service.state(shipment.getId(), null, null).current().changed()).isNull();
        charge.setNetAmount(new BigDecimal("130"));
        assertThat(service.state(shipment.getId(), null, null).current().changed()).contains("130.00");
    }

    @Test
    @DisplayName("cancelling needs a reason")
    void cancel() {
        CashBill b = issue(null);
        when(bills.findLive(any(), any())).thenReturn(Optional.of(b));
        assertThatThrownBy(() -> service.cancel(shipment.getId(), " ")).isInstanceOf(BusinessRuleException.class);
        service.cancel(shipment.getId(), "wrong GSTIN");
        assertThat(b.getStatus()).isEqualTo(CashBill.Status.CANCELLED);
        assertThat(lines).singleElement().extracting(CashBillShipment::getLive).isNull();
    }

    private Shipment another(String number, String sender, String pincode, String freight, String gst, String net) {
        Shipment s = Shipment.builder().shipmentNumber(number).senderName(sender).senderContact("9800000001").deliveryPincode(pincode)
                .receiverName("R").paymentModeId(MODE).status(ShipmentStatus.BOOKED).build();
        s.setId(UUID.randomUUID());
        when(shipments.getById(s.getId())).thenReturn(s);
        when(shipmentRepository.findByIdWithinCompany(eq(s.getId()), any())).thenReturn(Optional.of(s));
        when(charges.findByShipmentIdWithinCompany(eq(s.getId()), any())).thenReturn(Optional.of(ShipmentCharge.builder()
                .freight(new BigDecimal(freight)).gstAmount(new BigDecimal(gst)).netAmount(new BigDecimal(net)).build()));
        return s;
    }

    private static List<UUID> ids(Shipment... all) {
        return Stream.of(all).map(Shipment::getId).toList();
    }

    private CashBillService.View combined(Boolean gst, Shipment... all) {
        return service.issueCombined(ids(all), new CashBillService.IssueCommand(null, null, null, gst, null));
    }

    @Test
    @DisplayName("several shipments: one number, the sums, one line each; a change in any of them is reported; cancelling frees all")
    void combinedBill() {
        Shipment a = another("A1", "Asha", "411030", "100", "18", "118");
        Shipment b = another("A2", " asha ", "411030", "50.05", "9.01", "59.06");

        CashBillService.Preview p = service.preview(List.of(a.getId(), b.getId(), a.getId()), null, null);
        assertThat(p.state().notAllowed()).isNull();
        assertThat(p.state().gstCharged()).isTrue();
        assertThat(p.differentCustomers()).isFalse();
        assertThat(p.shipments()).extracting(CashBillService.PreviewShipment::shipmentNumber).containsExactly("A1", "A2");
        assertThat(p.state().total()).isEqualByComparingTo("177.06");
        verify(bills, never()).advanceSeries(any(), any());

        CashBillService.View v = combined(null, a, b);
        verify(bills, times(1)).advanceSeries(any(), any());
        assertThat(v.bill().getTaxableAmount()).isEqualByComparingTo("150.05");
        // 27.01 halved: 13.50 each, the odd paisa in the round-off.
        assertThat(v.bill().getCgstAmount()).isEqualByComparingTo("13.50");
        assertThat(v.bill().getRoundOff()).isEqualByComparingTo("0.01");
        assertThat(v.bill().getTotalAmount()).isEqualByComparingTo("177.06");
        assertThat(v.lines()).singleElement().satisfies(l -> assertThat(l.amount()).isEqualByComparingTo("150.05"));
        assertThat(v.shipments()).extracting(CashBillShipment::getAmount).containsExactly(new BigDecimal("100.00"), new BigDecimal("50.05"));

        when(bills.findLive(any(), any())).thenReturn(Optional.of(v.bill()));
        assertThat(service.state(b.getId(), null, null).current().changed()).isNull();
        a.setStatus(ShipmentStatus.CANCELLED);
        assertThat(service.state(b.getId(), null, null).current().changed()).startsWith("A1: ").contains("cancelled");

        service.cancel(b.getId(), "wrong name");
        assertThat(lines).hasSize(2).allSatisfy(l -> assertThat(l.getLive()).isNull());
    }

    @Test
    @DisplayName("several shipments charged no GST: it is added, and the total rounded, once for the whole bill")
    void combinedGstAdded() {
        Shipment a = another("A1", "Asha", "411030", "84", "0", "84");
        Shipment b = another("A2", "Asha", "411030", "84", "0", "84");
        assertThat(service.preview(ids(a, b), null, null).state().total()).isEqualByComparingTo("168");
        CashBillService.View v = combined(true, a, b);
        // 168 + 30.24 = 198.24, not twice 99.12 rounded.
        assertThat(v.bill().getCgstAmount()).isEqualByComparingTo("15.12");
        assertThat(v.bill().getTotalAmount()).isEqualByComparingTo("198");
        when(bills.findLive(any(), any())).thenReturn(Optional.of(v.bill()));
        assertThat(service.state(a.getId(), null, null).current().changed()).isNull();
        when(bills.findLive(any(), any())).thenReturn(Optional.empty());

        // One was charged GST: the bill has GST for both, at that rate.
        CashBillService.State mixed = service.preview(ids(a, another("A3", "Asha", "411030", "100", "5", "105")), null, null).state();
        assertThat(mixed.gstCharged()).isTrue();
        assertThat(mixed.gstPercent()).isEqualByComparingTo("5");
        assertThat(mixed.gst()).isEqualByComparingTo("9.20");
        assertThat(mixed.bookedTotal()).isEqualByComparingTo("189");
        assertThat(mixed.total()).isEqualByComparingTo("193");
    }

    @Test
    @DisplayName("several shipments: refused as a whole, naming the shipment, and no number used")
    void combinedRefusals() {
        Shipment a = another("A1", "Asha", "411030", "100", "18", "118");
        Shipment b = another("A2", "Ravi", "411030", "100", "18", "118");
        assertThat(service.preview(ids(a, b), null, null).differentCustomers()).isTrue();

        when(bills.findLive(any(), eq(b.getId()))).thenReturn(Optional.of(CashBill.builder().billNumber("CB/2026-27/0001").build()));
        combinedRefused("A2: Already on bill CB/2026-27/0001", null, a, b);
        combinedRefused("must show it", false, a, another("A3", "Asha", "411030", "84", "0", "84"));
        combinedRefused("different rates (18%, 5%)", null, a, another("A4", "Asha", "411030", "100", "5", "105"));
        assertThatThrownBy(() -> service.preview(List.of(), null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Choose");
        assertThatThrownBy(() -> service.preview(Stream.generate(UUID::randomUUID).limit(51).toList(), null, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at most 50");
    }

    @Test
    @DisplayName("shipments to different states: one bill without GST, not with it")
    void combinedStates() {
        Shipment pune = another("A1", "Asha", "411030", "84", "0", "84");
        Shipment surat = another("A2", "Asha", "395003", "84", "0", "84");
        when(state.getResultList()).thenReturn(List.of("Maharashtra"), List.of("Gujarat"));
        combinedRefused("MAHARASHTRA, GUJARAT", true, pune, surat);
        when(state.getResultList()).thenReturn(List.of("Maharashtra"), List.of("Gujarat"));
        CashBill b = combined(null, pune, surat).bill();
        assertThat(b.getTotalAmount()).isEqualByComparingTo("168");
        assertThat(b.getSupplyState()).isEqualTo("Several states");
        assertThat(b.getSupplyStateCode()).isNull();
    }

    private void combinedRefused(String why, Boolean gst, Shipment... all) {
        assertThatThrownBy(() -> combined(gst, all)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(why);
        verify(bills, never()).advanceSeries(any(), any());
    }
}
