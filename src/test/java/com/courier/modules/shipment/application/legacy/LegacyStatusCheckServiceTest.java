package com.courier.modules.shipment.application.legacy;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.application.legacy.LegacyStatusCheckService.CheckedRow;
import com.courier.modules.shipment.application.legacy.LegacyStatusCheckService.Outcome;
import com.courier.modules.shipment.application.legacy.LegacyStatusCheckService.StatusReport;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacyStatusCheckServiceTest {

    final UUID company = UUID.randomUUID();
    final UUID paid = UUID.randomUUID();
    final UUID cod = UUID.randomUUID();
    final EntityManager em = mock(EntityManager.class);
    final BranchRepository branches = mock(BranchRepository.class);
    final PaymentModeRepository payments = mock(PaymentModeRepository.class);
    final ShipmentRepository shipments = mock(ShipmentRepository.class);
    final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    final LegacyStatusCheckService service =
            new LegacyStatusCheckService(em, branches, payments, shipments, history, assignments);

    final List<Shipment> ours = new ArrayList<>();
    Branch kothrud;
    Branch baner;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        kothrud = branch("KOT", "Kothrud");
        baner = branch("BAN", "Baner");
        when(branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(company, BranchStatus.ACTIVE))
                .thenReturn(List.of(kothrud, baner));
        PaymentMode p = new PaymentMode();
        p.setId(paid);
        PaymentMode c = new PaymentMode();
        c.setId(cod);
        c.setCollectAtDelivery(true);
        when(payments.findAllById(any())).thenReturn(List.of(p, c));
        query(Shipment.class, "from Shipment", ours);
        query(Object[].class, "from User", List.of());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @SuppressWarnings("unchecked")
    private <T> void query(Class<T> type, String containing, List<T> result) {
        TypedQuery<T> q = mock(TypedQuery.class);
        when(q.setParameter(anyString(), any())).thenReturn(q);
        when(q.getResultList()).thenAnswer(i -> new ArrayList<>(result));
        when(em.createQuery(contains(containing), eq(type))).thenReturn(q);
    }

    private static Branch branch(String code, String name) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setBranchCode(code);
        b.setBranchName(name);
        return b;
    }

    /** A shipment booked here, paid, to be delivered by Kothrud. */
    private Shipment booked(String number, ShipmentStatus status) {
        Shipment s = Shipment.builder().shipmentNumber(number).trackingNumber("T" + number).status(status)
                .bookingBranchId(baner.getId()).deliveryBranchId(kothrud.getId()).paymentModeId(paid).build();
        s.setId(UUID.randomUUID());
        ours.add(s);
        return s;
    }

    private Shipment imported(String number, ShipmentStatus status) {
        Shipment s = booked(number, status);
        s.setLegacyOrderId(number);
        s.setTrackingNumber(number);
        return s;
    }

    private static InputStream sheet(String[]... rows) throws Exception {
        return sheetWith(new String[]{"Order ID", "Status", "Branch"}, rows);
    }

    private static InputStream sheetWith(String[] headers, String[]... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Invoices");
            Row h = s.createRow(0);
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            int n = 1;
            for (String[] r : rows) {
                Row x = s.createRow(n++);
                for (int i = 0; i < r.length; i++) x.createCell(i).setCellValue(r[i]);
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private CheckedRow only(String number, String oldStatus) throws Exception {
        return service.preview(sheet(new String[]{number, oldStatus, "Baner"})).lines().get(0);
    }

    @Test
    void checkSortsRowsIntoGroupsAndSavesNothing() throws Exception {
        Shipment behind = booked("1001", ShipmentStatus.IN_SCAN);
        booked("1002", ShipmentStatus.DELIVERED);
        booked("1003", ShipmentStatus.DELIVERED);
        booked("1005", ShipmentStatus.BOOKED);

        StatusReport r = service.preview(sheet(
                new String[]{"1001", "delivered", ""},
                new String[]{"1002", "Delivered", ""},
                new String[]{"1003", "delivery", ""},
                new String[]{"1004", "delivered", ""},
                new String[]{"1005", "lost in space", ""}));

        assertThat(r.lines()).extracting(CheckedRow::outcome).containsExactly(
                Outcome.CHANGED, Outcome.SAME, Outcome.REVIEW, Outcome.NOT_FOUND, Outcome.ERROR);
        assertThat(List.of(r.rows(), r.found(), r.changed(), r.same(), r.review(), r.notFound(), r.errors()))
                .containsExactly(5, 4, 1, 1, 1, 1, 1);
        assertThat(r.applied()).isFalse();
        assertThat(r.lines().get(0).ourStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(r.lines().get(0).sheetStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(behind.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        verify(shipments, never()).save(any());
        verify(history, never()).save(any());
        verify(assignments, never()).save(any());
    }

    @Test
    void applyMovesTheStatusOnWithHistoryAndDelivery() throws Exception {
        Shipment s = booked("1001", ShipmentStatus.IN_SCAN);
        s.setUndeliveredOpen(true);

        StatusReport r = service.apply(sheet(new String[]{"1001", "delivered", "Baner"}, new String[]{"9999", "delivered", "Baner"}));

        assertThat(r.applied()).isTrue();
        assertThat(r.changed()).isEqualTo(1);
        assertThat(r.lines().get(0).ourStatus()).as("the status before the change").isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(s.isUndeliveredOpen()).isFalse();
        assertThat(s.getCurrentLocationId()).as("its own delivery branch, not the sheet's").isEqualTo(kothrud.getId());
        assertThat(s.isPodApproved()).as("approving the POD later still credits the commission").isFalse();
        verify(shipments).save(s);

        ArgumentCaptor<ShipmentStatusHistory> h = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(history).save(h.capture());
        assertThat(h.getValue().getPreviousStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(h.getValue().getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        ArgumentCaptor<DeliveryAssignment> a = ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(assignments).save(a.capture());
        assertThat(a.getValue().getStatus()).isEqualTo(DeliveryAssignmentStatus.DELIVERED);
        assertThat(a.getValue().getDeliveryBranchId()).isEqualTo(kothrud.getId());
    }

    @Test
    void anImportedShipmentFollowsTheSheetsBranchAndItsPodIsApproved() throws Exception {
        Shipment s = imported("708001", ShipmentStatus.OUT_FOR_DELIVERY);
        service.apply(sheet(new String[]{"708001", "delivered", "Baner Branch"}));
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(s.getCurrentLocationId()).isEqualTo(baner.getId());
        assertThat(s.isPodApproved()).isTrue();
    }

    @Test
    void goingOutAgainLeavesTheOldRun() throws Exception {
        Shipment s = booked("1001", ShipmentStatus.IN_SCAN);
        DeliveryAssignment old = DeliveryAssignment.builder().shipmentId(s.getId()).drsNumber("DRS-1").build();
        when(assignments.findByShipmentIdIn(List.of(s.getId()))).thenReturn(List.of(old));
        service.apply(sheet(new String[]{"1001", "delivery", ""}));
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(old.getDrsNumber()).isNull();
        assertThat(old.getStatus()).isEqualTo(DeliveryAssignmentStatus.ASSIGNED);
        verify(assignments).restoreAllRemoved(any(), any());
    }

    @Test
    void aDeliveryAfterAFailedAttemptKeepsTheSheetsDate() throws Exception {
        Shipment s = booked("1001", ShipmentStatus.IN_SCAN);
        DeliveryAssignment old = DeliveryAssignment.builder().shipmentId(s.getId())
                .assignedAt(java.time.Instant.parse("2026-11-20T05:00:00Z")).build();
        when(assignments.findByShipmentIdIn(List.of(s.getId()))).thenReturn(List.of(old));
        service.apply(sheetWith(new String[]{"Order ID", "Status", "Outscan Date", "Updation Date"},
                new String[]{"1001", "delivered", "2026-11-27 10:00:00", "2026-11-28"}));
        assertThat(old.getDeliveredAt()).isEqualTo(java.time.Instant.parse("2026-11-28T06:30:00Z"));
    }

    @Test
    void shipmentsInAnotherFlowAreLeftForReview() throws Exception {
        for (ShipmentStatus st : List.of(ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED,
                ShipmentStatus.DISPATCHED, ShipmentStatus.FORWARDED, ShipmentStatus.RETURNED, ShipmentStatus.CANCELLED)) {
            ours.clear();
            Shipment s = booked("1001", st);
            StatusReport r = service.apply(sheet(new String[]{"1001", "delivered", ""}));
            assertThat(r.review()).as(st.name()).isEqualTo(1);
            assertThat(s.getStatus()).isEqualTo(st);
        }
        verify(shipments, never()).save(any());
    }

    @Test
    void moneyAndReturnCasesAreLeftForReview() throws Exception {
        booked("1001", ShipmentStatus.OUT_FOR_DELIVERY).setPaymentModeId(cod);
        assertThat(only("1001", "delivered").outcome()).isEqualTo(Outcome.REVIEW);
        assertThat(only("1001", "delivered").message()).contains("COD / To Pay");

        ours.clear();
        booked("1002", ShipmentStatus.BOOKED);
        assertThat(only("1002", "cancelled").outcome()).isEqualTo(Outcome.REVIEW);

        ours.clear();
        booked("1003", ShipmentStatus.IN_SCAN).setRto(true);
        assertThat(only("1003", "delivered").outcome()).isEqualTo(Outcome.REVIEW);

        ours.clear();
        booked("1004", ShipmentStatus.BOOKED).setForwardState("SUBMITTING");
        assertThat(only("1004", "delivered").outcome()).isEqualTo(Outcome.REVIEW);

        // Imported: its money stayed in the old software, so none of that applies.
        ours.clear();
        imported("708001", ShipmentStatus.BOOKED).setPaymentModeId(cod);
        assertThat(only("708001", "cancelled").outcome()).isEqualTo(Outcome.CHANGED);
        assertThat(only("708001", "delivered").outcome()).isEqualTo(Outcome.CHANGED);
    }

    @Test
    void deliveredHereButCancelledInTheSheetIsReview() throws Exception {
        imported("708001", ShipmentStatus.DELIVERED);
        assertThat(only("708001", "cancelled").outcome()).isEqualTo(Outcome.REVIEW);
    }

    @Test
    void needsABranchFromTheShipmentOrTheSheet() throws Exception {
        booked("1001", ShipmentStatus.BOOKED).setDeliveryBranchId(null);
        assertThat(service.preview(sheet(new String[]{"1001", "delivered", "Nowhere"})).review()).isEqualTo(1);
        assertThat(service.preview(sheet(new String[]{"1001", "delivered", "Baner"})).changed()).isEqualTo(1);
    }

    @Test
    void everyRowOfARepeatedNumberIsAnError() throws Exception {
        Shipment s = booked("1001", ShipmentStatus.BOOKED);
        StatusReport r = service.apply(sheet(new String[]{"1001", "delivered", ""}, new String[]{"1001", "delivery", ""}));
        assertThat(r.errors()).isEqualTo(2);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    void matchesTrackingNumbersInAnyCaseAndRefusesTwoMatches() throws Exception {
        Shipment a = booked("pun-1", ShipmentStatus.IN_SCAN);
        assertThat(only("TPUN-1", "delivered").shipmentId()).isEqualTo(a.getId());
        booked("2002", ShipmentStatus.IN_SCAN).setTrackingNumber("PUN-1");
        assertThat(only("PUN-1", "delivered").outcome()).isEqualTo(Outcome.REVIEW);
    }

    @Test
    void needsOnlyOrderIdAndStatus() throws Exception {
        booked("1001", ShipmentStatus.IN_SCAN);
        assertThat(service.preview(sheetWith(new String[]{"Order ID", "Status"}, new String[]{"1001", "delivered"})).changed())
                .isEqualTo(1);
        assertThatThrownBy(() -> service.preview(sheetWith(new String[]{"Order ID"}, new String[]{"1001"})))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Status");
    }

    @Test
    void template_isASheetThisCheckReads_withKnownStatuses() throws Exception {
        List<LegacySheet.OldRow> rows = LegacySheet.read(new java.io.ByteArrayInputStream(service.template()), List.of("Order ID", "Status"));

        assertThat(rows).extracting(LegacySheet.OldRow::orderId).containsExactly("OCCPL00131", "OCCPL00132", "OCCPL00133");
        assertThat(rows).allSatisfy(r -> assertThat(LegacyShipmentImportService.status(r.status())).isNotNull());
    }
}
