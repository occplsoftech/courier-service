package com.courier.modules.shipment.infrastructure;

import com.courier.modules.finance.domain.BranchUserActivityPort.Booking;
import com.courier.modules.finance.domain.BranchUserActivityPort.Delivery;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentUserActivityDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 11, 28);

    @Mock private ShipmentRepository shipments;
    @Mock private ShipmentPaymentRepository payments;
    @Mock private ShipmentChargeRepository charges;
    @Mock private DeliveryAssignmentRepository runs;
    @Mock private PaymentModeService paymentModes;
    @Mock private com.courier.modules.master.application.PincodeService pincodes;
    @Mock private com.courier.modules.shipment.domain.DeliveryCollectionRepository collections;

    private ShipmentUserActivityDirectory directory;
    private final PaymentMode paid = mode("Paid", true, false, false, false);
    private final PaymentMode toPay = mode("To Pay", false, true, false, false);
    private final PaymentMode cod = mode("COD", false, true, true, false);
    private final PaymentMode credit = mode("Credit", false, false, false, true);

    @BeforeEach
    void setUp() {
        directory = new ShipmentUserActivityDirectory(shipments, payments, charges, runs, paymentModes, pincodes, collections);
        for (PaymentMode m : List.of(paid, toPay, cod, credit)) {
            when(paymentModes.getById(m.getId())).thenReturn(m);
        }
    }

    @Test
    @DisplayName("payment kinds follow the payment mode's flags")
    void kinds() {
        assertThat(ShipmentUserActivityDirectory.kindOf(paid)).isEqualTo(PaymentKind.PAID);
        assertThat(ShipmentUserActivityDirectory.kindOf(toPay)).isEqualTo(PaymentKind.TO_PAY);
        assertThat(ShipmentUserActivityDirectory.kindOf(cod)).isEqualTo(PaymentKind.COD);
        assertThat(ShipmentUserActivityDirectory.kindOf(credit)).isEqualTo(PaymentKind.CREDIT);
    }

    @Test
    @DisplayName("a Paid booking takes its counter payment; one booked before counter payments existed counts as cash")
    void counterPayments() {
        Shipment upi = shipment("S1", paid, null);
        Shipment legacy = shipment("S2", paid, null);
        Shipment pending = shipment("S3", paid, null);
        when(shipments.findAllByCompanyIdAndBookingBranchIdAndBookingDateBetween(COMPANY, BRANCH, DAY, DAY))
                .thenReturn(List.of(upi, legacy, pending));
        when(charges.findByShipmentIdIn(anyCollection())).thenReturn(List.of(
                charge(upi, "300"), charge(legacy, "450"), charge(pending, "200")));
        when(payments.findAllByShipmentIdIn(anyCollection())).thenReturn(List.of(
                payment(upi, ShipmentPayment.Method.UPI_QR, ShipmentPayment.Status.PAID, "300"),
                payment(pending, ShipmentPayment.Method.RAZORPAY, ShipmentPayment.Status.PENDING, "200")));

        Map<String, Booking> byNumber = directory.bookings(COMPANY, BRANCH, DAY, DAY).stream()
                .collect(java.util.stream.Collectors.toMap(Booking::shipmentNumber, b -> b));

        assertThat(byNumber.get("S1").counterMethod()).isEqualTo("UPI_QR");
        assertThat(byNumber.get("S1").counterAmount()).isEqualByComparingTo("300");
        assertThat(byNumber.get("S2").counterMethod()).isEqualTo("CASH");
        assertThat(byNumber.get("S2").counterPaid()).isTrue();
        assertThat(byNumber.get("S2").counterAmount()).isEqualByComparingTo("450");
        assertThat(byNumber.get("S3").counterPaid()).isFalse();
        assertThat(byNumber.get("S3").counterAmount()).isEqualByComparingTo("0");
        assertThat(byNumber.get("S1").bookedBy()).isEqualTo(USER);
    }

    @Test
    @DisplayName("on delivery: freight for To-Pay and counter COD, the customer's COD amount for a portal COD")
    void deliveryCollection() {
        Shipment topay = shipment("T1", toPay, null);
        Shipment counterCod = shipment("C1", cod, null);
        Shipment portalCod = shipment("C2", cod, new BigDecimal("1500"));
        Shipment billed = shipment("K1", credit, null);
        List<Shipment> all = List.of(topay, counterCod, portalCod, billed);
        when(runs.findForBranchAssignedOrDeliveredBetween(any(), any(), any(), any()))
                .thenReturn(all.stream().map(s -> run(s, s != billed)).toList());
        when(shipments.findAllByCompanyIdAndIdIn(any(), anyCollection())).thenReturn(all);
        when(charges.findByShipmentIdIn(anyCollection())).thenReturn(List.of(
                charge(topay, "250"), charge(counterCod, "320"), charge(portalCod, "90"), charge(billed, "600")));

        Map<String, Delivery> byNumber = directory.deliveries(COMPANY, BRANCH, Instant.EPOCH, Instant.now()).stream()
                .collect(java.util.stream.Collectors.toMap(Delivery::shipmentNumber, d -> d));

        assertThat(byNumber.get("T1").amountToCollect()).isEqualByComparingTo("250");
        assertThat(byNumber.get("C1").amountToCollect()).isEqualByComparingTo("320");
        assertThat(byNumber.get("C2").amountToCollect()).isEqualByComparingTo("1500");
        assertThat(byNumber.get("K1").amountToCollect()).isEqualByComparingTo("0");
        assertThat(byNumber.get("K1").deliveredAt()).as("still out").isNull();
        assertThat(byNumber.get("T1").deliveredAt()).isNotNull();
        assertThat(byNumber.get("T1").deliveryUserId()).isEqualTo(USER);
    }

    @Test
    @DisplayName("a delivery is paid online only when its collection is ONLINE and PAID; no row or cash counts as cash")
    void paidOnlineFlag() {
        Shipment online = shipment("O1", toPay, null);
        Shipment onlinePending = shipment("O2", toPay, null);
        Shipment cash = shipment("O3", toPay, null);
        Shipment legacy = shipment("O4", toPay, null);
        List<Shipment> all = List.of(online, onlinePending, cash, legacy);
        when(runs.findForBranchAssignedOrDeliveredBetween(any(), any(), any(), any()))
                .thenReturn(all.stream().map(s -> run(s, true)).toList());
        when(shipments.findAllByCompanyIdAndIdIn(any(), anyCollection())).thenReturn(all);
        when(charges.findByShipmentIdIn(anyCollection())).thenReturn(List.of(
                charge(online, "380"), charge(onlinePending, "100"), charge(cash, "420"), charge(legacy, "50")));
        when(collections.findAllByShipmentIdIn(anyCollection())).thenReturn(List.of(
                collection(online, com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE,
                        com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID),
                collection(onlinePending, com.courier.modules.shipment.domain.DeliveryCollection.Method.ONLINE,
                        com.courier.modules.shipment.domain.DeliveryCollection.Status.PENDING),
                collection(cash, com.courier.modules.shipment.domain.DeliveryCollection.Method.CASH,
                        com.courier.modules.shipment.domain.DeliveryCollection.Status.PAID)));

        Map<String, Delivery> byNumber = directory.deliveries(COMPANY, BRANCH, Instant.EPOCH, Instant.now()).stream()
                .collect(java.util.stream.Collectors.toMap(Delivery::shipmentNumber, d -> d));

        assertThat(byNumber.get("O1").paidOnline()).isTrue();
        assertThat(byNumber.get("O2").paidOnline()).isFalse();
        assertThat(byNumber.get("O3").paidOnline()).isFalse();
        assertThat(byNumber.get("O4").paidOnline()).isFalse();
        org.mockito.Mockito.verify(collections, org.mockito.Mockito.times(1)).findAllByShipmentIdIn(anyCollection());
    }

    private static com.courier.modules.shipment.domain.DeliveryCollection collection(Shipment s,
            com.courier.modules.shipment.domain.DeliveryCollection.Method m, com.courier.modules.shipment.domain.DeliveryCollection.Status st) {
        com.courier.modules.shipment.domain.DeliveryCollection c = new com.courier.modules.shipment.domain.DeliveryCollection();
        c.setShipmentId(s.getId());
        c.setMethod(m);
        c.setStatus(st);
        return c;
    }

    private static PaymentMode mode(String name, boolean atBooking, boolean atDelivery, boolean cod, boolean credit) {
        PaymentMode m = new PaymentMode();
        m.setName(name);
        m.setCollectAtBooking(atBooking);
        m.setCollectAtDelivery(atDelivery);
        m.setCashOnDelivery(cod);
        m.setRequiresCreditAccount(credit);
        return m;
    }

    @Test
    @DisplayName("receivers: name, the picked area of the pincode, the booked city (else the pincode's)")
    void receivers() {
        Shipment a = Shipment.builder().shipmentNumber("R1").receiverName("Asha Patil").deliveryPincode("411038")
                .toCity("Pune").build();
        Shipment b = Shipment.builder().shipmentNumber("R2").receiverName("Ravi").deliveryPincode("400001").build();
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), any()))
                .thenReturn(List.of(a, b));
        when(pincodes.geography("411038", null)).thenReturn(java.util.Optional.of(
                new com.courier.modules.master.application.PincodeGeography("411038", "Kothrud", "PUNE CITY", "Pune", "MH")));
        when(pincodes.geography("400001", null)).thenReturn(java.util.Optional.of(
                new com.courier.modules.master.application.PincodeGeography("400001", "Fort", "Mumbai", "Mumbai", "MH")));

        var out = directory.receiversOf(COMPANY, List.of("R1", "R2"));

        assertThat(out.get("R1")).isEqualTo(new com.courier.modules.finance.domain.BranchUserActivityPort.Receiver(
                "R1", "Asha Patil", "Kothrud", "Pune"));
        assertThat(out.get("R2")).isEqualTo(new com.courier.modules.finance.domain.BranchUserActivityPort.Receiver(
                "R2", "Ravi", "Fort", "Mumbai"));
    }

    private static Shipment shipment(String number, PaymentMode mode, BigDecimal codAmount) {
        Shipment s = Shipment.builder().shipmentNumber(number).bookingBranchId(BRANCH).bookingDate(DAY)
                .paymentModeId(mode.getId()).status(ShipmentStatus.BOOKED).codAmount(codAmount).build();
        s.setCreatedBy(USER);
        return s;
    }

    private static ShipmentCharge charge(Shipment s, String net) {
        ShipmentCharge c = ShipmentCharge.builder().shipmentId(s.getId()).build();
        c.setNetAmount(new BigDecimal(net));
        return c;
    }

    private static ShipmentPayment payment(Shipment s, ShipmentPayment.Method method, ShipmentPayment.Status status,
                                           String amount) {
        ShipmentPayment p = new ShipmentPayment();
        p.setShipmentId(s.getId());
        p.setMethod(method);
        p.setStatus(status);
        p.setAmount(new BigDecimal(amount));
        return p;
    }

    private static DeliveryAssignment run(Shipment s, boolean delivered) {
        DeliveryAssignment d = DeliveryAssignment.builder().shipmentId(s.getId()).deliveryBranchId(BRANCH)
                .deliveryUserId(USER).drsNumber("DRS1").assignedAt(Instant.parse("2026-11-28T03:00:00Z")).build();
        d.setStatus(delivered ? DeliveryAssignmentStatus.DELIVERED : DeliveryAssignmentStatus.ASSIGNED);
        d.setDeliveredAt(delivered ? Instant.parse("2026-11-28T08:00:00Z") : null);
        return d;
    }

    @Test
    @DisplayName("international bookings (shipments booked via INTERNATIONAL): a cash bill is in hand by its pay-by; a credit bill is credit")
    void internationalBookings() {
        Shipment cash = intl("AWB100", paid, "CASH");
        Shipment upi = intl("AWB101", paid, "UPI");
        Shipment billed = intl("AWB102", credit, "CREDIT");
        when(shipments.findAllByCompanyIdAndBookingBranchIdAndBookingDateBetween(COMPANY, BRANCH, DAY, DAY))
                .thenReturn(List.of(cash, upi, billed));
        when(charges.findByShipmentIdIn(anyCollection())).thenReturn(List.of(
                charge(cash, "1180.00"), charge(upi, "500.00"), charge(billed, "900.00")));
        when(payments.findAllByShipmentIdIn(anyCollection())).thenReturn(List.of());

        Map<String, Booking> byNumber = directory.bookings(COMPANY, BRANCH, DAY, DAY).stream()
                .collect(java.util.stream.Collectors.toMap(Booking::shipmentNumber, b -> b));

        Booking a = byNumber.get("AWB100");
        assertThat(a.kind()).isEqualTo(PaymentKind.PAID);
        assertThat(a.counterMethod()).isEqualTo("CASH");
        assertThat(a.counterPaid()).isTrue();
        assertThat(a.counterAmount()).isEqualByComparingTo("1180.00");
        assertThat(a.bookedBy()).isEqualTo(USER);
        assertThat(byNumber.get("AWB101").counterMethod()).isEqualTo("UPI");
        assertThat(byNumber.get("AWB102").kind()).isEqualTo(PaymentKind.CREDIT);
        assertThat(byNumber.get("AWB102").counterMethod()).isNull();
        assertThat(byNumber.get("AWB102").counterAmount()).isEqualByComparingTo("0");
    }

    private static Shipment intl(String awb, PaymentMode mode, String payBy) {
        Shipment s = shipment(awb, mode, null);
        s.setBookedVia(com.courier.modules.shipment.domain.BookedVia.INTERNATIONAL);
        s.setIntlPayBy(payBy);
        return s;
    }
}
