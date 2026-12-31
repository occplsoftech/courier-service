package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRun;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunLine;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunLineRepository;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.ChargeRecalculation;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChargeRecalculationServiceTest {

    static final UUID COMPANY = UUID.randomUUID();
    static final UUID CUSTOMER = UUID.randomUUID();
    static final LocalDate FROM = LocalDate.of(2026, 12, 1), TO = LocalDate.of(2026, 12, 14);

    final UUID free = UUID.randomUUID(), pending = UUID.randomUUID(), approved = UUID.randomUUID(), alsoOnPending = UUID.randomUUID();
    final UUID pendingInvoice = UUID.randomUUID(), approvedInvoice = UUID.randomUUID();

    ShipmentService shipments = mock(ShipmentService.class);
    CustomerBillingService billing = mock(CustomerBillingService.class);
    CustomerInvoiceGenerator generator = mock(CustomerInvoiceGenerator.class);
    CustomerInvoiceRepository invoices = mock(CustomerInvoiceRepository.class);
    CustomerInvoiceLineRepository invoiceLines = mock(CustomerInvoiceLineRepository.class);
    ChargeRecalculationRunRepository runs = mock(ChargeRecalculationRunRepository.class);
    ChargeRecalculationRunLineRepository runLines = mock(ChargeRecalculationRunLineRepository.class);
    EntityManager em = mock(EntityManager.class);
    ChargeRecalculationService service;
    CustomerInvoice pendingOne;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new ChargeRecalculationService(shipments, billing, generator, invoices, invoiceLines, runs, runLines);
        ReflectionTestUtils.setField(service, "em", em);
        query("SELECT s.id FROM shipments", List.of(bytes(free), bytes(pending), bytes(approved), bytes(alsoOnPending)));
        query("SELECT l.shipment_id", List.of(
                new Object[]{bytes(pending), bytes(pendingInvoice), "BI2612-0001", ApprovalStatus.PENDING_APPROVAL.name()},
                new Object[]{bytes(alsoOnPending), bytes(pendingInvoice), "BI2612-0001", ApprovalStatus.PENDING_APPROVAL.name()},
                new Object[]{bytes(approved), bytes(approvedInvoice), "BI2611-0009", ApprovalStatus.APPROVED.name()}));
        query("SELECT COALESCE(NULLIF", List.of("Asha Admin"));
        priced(free, "100", "250");
        priced(pending, "100", "180");
        priced(approved, "100", "300");
        when(shipments.recalculateCreditCharges(eq(alsoOnPending), anyBoolean(), any())).thenReturn(
                new ChargeRecalculation(alsoOnPending, "S4", FROM, "BOOKED", new BigDecimal("90"), new BigDecimal("90"),
                        ChargeRecalculation.UNCHANGED, null, List.of()));
        pendingOne = CustomerInvoice.builder().customerId(CUSTOMER).invoiceNumber("BI2612-0001").periodFrom(FROM).periodTo(TO).build();
        ReflectionTestUtils.setField(pendingOne, "id", pendingInvoice);
        when(invoices.findByIdWithinCompany(pendingInvoice, COMPANY)).thenReturn(Optional.of(pendingOne));
        when(invoiceLines.findByInvoice(COMPANY, pendingInvoice)).thenReturn(List.of(
                CustomerInvoiceLine.builder().shipmentId(pending).build(), CustomerInvoiceLine.builder().shipmentId(alsoOnPending).build()));
        CustomerInvoice replacement = CustomerInvoice.builder().invoiceNumber("BI2612-0002").build();
        when(generator.generate(eq(CUSTOMER), eq(TO), eq(InvoiceSource.MANUAL), any(), anyString())).thenReturn(Optional.of(replacement));
        when(runs.save(any())).thenAnswer(i -> {
            ChargeRecalculationRun r = i.getArgument(0);
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(r, "createdBy", UUID.randomUUID());   // JPA auditing, in the app
            return r;
        });
        when(runLines.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("preview: an approved invoice's shipment is skipped (debit/credit note), a pending one is listed to be raised again")
    void previewAppliesTheInvoiceRule() {
        var p = service.preview(CUSTOMER, FROM, TO, ChargeRecalculationService.Scope.EVERYTHING);

        assertThat(p.rows()).extracting(r -> r.shipment().outcome()).containsExactly(
                ChargeRecalculation.CHANGES, ChargeRecalculation.CHANGES, ChargeRecalculation.SKIPPED, ChargeRecalculation.UNCHANGED);
        assertThat(p.rows().get(2).shipment().message()).contains("BI2611-0009").contains("debit or credit note");
        assertThat(p.rows().get(2).shipment().newNet()).isEqualByComparingTo("300");   // still shown
        assertThat(p.pendingInvoices()).containsExactly("BI2612-0001");
        assertThat(p.totals().changes()).isEqualTo(2);
        assertThat(p.totals().skipped()).isEqualTo(1);
        assertThat(p.totals().previousTotal()).isEqualByComparingTo("290");   // 100 + 100 + 90, the skipped one left out
        assertThat(p.totals().newTotal()).isEqualByComparingTo("520");
        assertThat(p.totals().difference()).isEqualByComparingTo("230");
        verify(shipments, never()).recalculateCreditCharges(any(), eq(true), any());
    }

    @Test
    @DisplayName("ODA only: every booking is priced for its ODA alone; a pending invoice is still raised again, an approved one left")
    void odaOnly() {
        for (UUID id : List.of(free, pending, approved, alsoOnPending)) {
            when(shipments.recalculateForOda(eq(id), anyBoolean(), any())).thenAnswer(i -> new ChargeRecalculation(id, "S", FROM, "BOOKED",
                    new BigDecimal("100"), new BigDecimal("400"), i.getArgument(1) ? ChargeRecalculation.CHANGED : ChargeRecalculation.CHANGES,
                    null, List.of()));
        }

        var p = service.preview(CUSTOMER, FROM, TO, ChargeRecalculationService.Scope.ODA);
        assertThat(p.pendingInvoices()).hasSize(1);
        service.apply(CUSTOMER, FROM, TO, List.of(free), "ODA charge", ChargeRecalculationService.Scope.ODA);

        verify(shipments).recalculateForOda(free, true, "ODA charge");
        verify(shipments, never()).recalculateForOda(eq(approved), eq(true), any());
        verify(shipments, never()).recalculateCreditCharges(any(), anyBoolean(), any());
        verify(shipments, never()).recalculateForRoundOff(any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("round-off only: every booking is priced for the round-off alone, in the preview and on apply")
    void roundOffOnly() {
        for (UUID id : List.of(pending, approved, alsoOnPending)) {
            when(shipments.recalculateForRoundOff(eq(id), anyBoolean(), any())).thenReturn(new ChargeRecalculation(id, "S", FROM, "BOOKED",
                    new BigDecimal("100"), new BigDecimal("100"), ChargeRecalculation.SKIPPED, "Rates also changed", List.of()));
        }
        when(shipments.recalculateForRoundOff(eq(free), anyBoolean(), any())).thenAnswer(i -> new ChargeRecalculation(free, "S1", FROM, "BOOKED",
                new BigDecimal("100"), new BigDecimal("110"), i.getArgument(1) ? ChargeRecalculation.CHANGED : ChargeRecalculation.CHANGES, null, List.of()));

        assertThat(service.preview(CUSTOMER, FROM, TO, ChargeRecalculationService.Scope.ROUND_OFF).totals().difference()).isEqualByComparingTo("10");
        service.apply(CUSTOMER, FROM, TO, List.of(), "Weight round-off", ChargeRecalculationService.Scope.ROUND_OFF);

        verify(shipments).recalculateForRoundOff(free, true, "Weight round-off");
        verify(shipments, never()).recalculateCreditCharges(any(), anyBoolean(), any());
        verify(billing, never()).cancel(any());
    }

    @Test
    @DisplayName("preview: a booking that cannot be priced shows on its own row; the others still show")
    void previewReportsUnpriceable() {
        when(shipments.recalculateCreditCharges(eq(free), anyBoolean(), any()))
                .thenThrow(new BusinessRuleException("No freight rate for pincode 400001."));
        query("SELECT shipment_number", List.of("S1"));

        var p = service.preview(CUSTOMER, FROM, TO, ChargeRecalculationService.Scope.EVERYTHING);

        assertThat(p.rows().get(0).shipment().outcome()).isEqualTo(ChargeRecalculation.SKIPPED);
        assertThat(p.rows().get(0).shipment().message()).isEqualTo("Cannot be priced: No freight rate for pincode 400001.");
        assertThat(p.rows()).hasSize(4);
    }

    @Test
    @DisplayName("apply: re-prices, cancels the pending invoice and raises it again with exactly its shipments; approved one untouched")
    void applyCancelsAndRaisesPendingInvoice() {
        var v = service.apply(CUSTOMER, FROM, TO, List.of(), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING);

        verify(shipments).recalculateCreditCharges(free, true, "Rate card set up late");
        verify(shipments).recalculateCreditCharges(pending, true, "Rate card set up late");
        verify(shipments, never()).recalculateCreditCharges(approved, true, "Rate card set up late");
        verify(shipments, never()).recalculateCreditCharges(alsoOnPending, true, "Rate card set up late");
        verify(billing).cancel(pendingInvoice);
        verify(billing, never()).cancel(approvedInvoice);
        verify(generator).generate(CUSTOMER, TO, InvoiceSource.MANUAL, Set.of(pending, alsoOnPending),
                "Replaces BI2612-0001 (charges recalculated)");
        assertThat(pendingOne.getRemarks()).isEqualTo("Cancelled: charges recalculated. Replaced by BI2612-0002.");

        ChargeRecalculationRun run = v.run();
        assertThat(run.getReason()).isEqualTo("Rate card set up late");
        assertThat(run.getShipmentsChanged()).isEqualTo(2);
        assertThat(run.getShipmentsSkipped()).isEqualTo(1);
        assertThat(run.getCancelledInvoices()).isEqualTo("BI2612-0001");
        assertThat(run.getNewInvoices()).isEqualTo("BI2612-0002");
        assertThat(v.runByName()).isEqualTo("Asha Admin");
        List<ChargeRecalculationRunLine> lines = v.lines();
        assertThat(lines).extracting(ChargeRecalculationRunLine::getOutcome)
                .containsExactly("CHANGED", "CHANGED", "SKIPPED", "UNCHANGED");
        assertThat(lines.get(1).getNewInvoiceNumber()).isEqualTo("BI2612-0002");
        assertThat(lines.get(3).getNewInvoiceNumber()).isEqualTo("BI2612-0002");   // moved with its invoice
        assertThat(lines.get(2).getNewInvoiceNumber()).isNull();
    }

    @Test
    @DisplayName("apply: only the ticked shipments; an invoice whose shipments do not change stays")
    void applyOnlyTicked() {
        service.apply(CUSTOMER, FROM, TO, List.of(free), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING);

        verify(shipments).recalculateCreditCharges(free, true, "Rate card set up late");
        verify(shipments, never()).recalculateCreditCharges(pending, true, "Rate card set up late");
        verify(billing, never()).cancel(any());
        verify(generator, never()).generate(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("apply: an unticked shipment on a re-raised invoice is in the register, moved at the same amount")
    void applyRecordsShipmentsCarriedToTheNewInvoice() {
        CustomerInvoiceLine carried = CustomerInvoiceLine.builder().invoiceId(pendingInvoice).shipmentId(alsoOnPending)
                .shipmentNumber("S4").amount(new BigDecimal("90")).build();
        when(invoiceLines.findByInvoice(COMPANY, pendingInvoice)).thenReturn(List.of(
                CustomerInvoiceLine.builder().invoiceId(pendingInvoice).shipmentId(pending).build(), carried));

        var v = service.apply(CUSTOMER, FROM, TO, List.of(pending), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING);

        assertThat(v.lines()).extracting(ChargeRecalculationRunLine::getShipmentNumber).contains("S4");
        ChargeRecalculationRunLine s4 = v.lines().stream().filter(l -> "S4".equals(l.getShipmentNumber())).findFirst().orElseThrow();
        assertThat(s4.getOutcome()).isEqualTo("UNCHANGED");
        assertThat(s4.getNewAmount()).isEqualByComparingTo("90");
        assertThat(s4.getInvoiceNumber()).isEqualTo("BI2612-0001");
        assertThat(s4.getNewInvoiceNumber()).isEqualTo("BI2612-0002");
        assertThat(s4.getMessage()).contains("moved");
    }

    @Test
    @DisplayName("apply: a reason is required; a shipment outside the period is refused; an unpriceable one stops the run")
    void applyRefusals() {
        assertThatThrownBy(() -> service.apply(CUSTOMER, FROM, TO, List.of(), " ", ChargeRecalculationService.Scope.EVERYTHING))
                .hasMessageContaining("reason");
        assertThatThrownBy(() -> service.apply(CUSTOMER, FROM, TO, List.of(UUID.randomUUID()), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING))
                .hasMessageContaining("not this customer's bookings");
        when(shipments.recalculateCreditCharges(eq(free), anyBoolean(), any()))
                .thenThrow(new BusinessRuleException("No freight rate."));
        query("SELECT shipment_number", List.of("S1"));
        assertThatThrownBy(() -> service.apply(CUSTOMER, FROM, TO, List.of(), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING))
                .hasMessageContaining("Shipment S1 cannot be priced: No freight rate.");
        verify(shipments, never()).recalculateCreditCharges(any(), eq(true), any());
        verify(billing, never()).cancel(any());
    }

    @Test
    @DisplayName("each booking is written and let go before the next one, so a long run does not slow down as it goes")
    void bookingsAreLetGo() {
        UUID one = UUID.randomUUID(), two = UUID.randomUUID();
        query("SELECT s.id FROM shipments", List.of(bytes(one), bytes(two)));
        priced(one, "100.00", "120.00");
        priced(two, "50.00", "60.00");
        service.apply(CUSTOMER, FROM, TO, List.of(), "Rate card set up late", ChargeRecalculationService.Scope.EVERYTHING);
        var order = org.mockito.Mockito.inOrder(em, shipments);
        for (boolean write : new boolean[]{false, true}) {
            for (UUID id : List.of(one, two)) {
                order.verify(shipments).recalculateCreditCharges(eq(id), eq(write), any());
                order.verify(em).flush();
                order.verify(em).clear();
            }
        }
    }

    @Test
    @DisplayName("the period must make sense and be at most a year")
    void periodChecks() {
        assertThatThrownBy(() -> service.preview(CUSTOMER, TO, FROM, ChargeRecalculationService.Scope.EVERYTHING)).hasMessageContaining("before");
        assertThatThrownBy(() -> service.preview(CUSTOMER, FROM, FROM.plusDays(400), ChargeRecalculationService.Scope.EVERYTHING)).hasMessageContaining("one year");
        assertThatThrownBy(() -> service.preview(CUSTOMER, null, TO, ChargeRecalculationService.Scope.EVERYTHING)).hasMessageContaining("period");
    }

    // ------------------------------------------------------------------ helpers

    private final List<Object[]> queries = new ArrayList<>();

    private void priced(UUID id, String before, String after) {
        when(shipments.recalculateCreditCharges(eq(id), anyBoolean(), any())).thenAnswer(i -> new ChargeRecalculation(id,
                "S" + id.toString().substring(0, 4), FROM, "BOOKED", new BigDecimal(before), new BigDecimal(after),
                (boolean) i.getArgument(1) ? ChargeRecalculation.CHANGED : ChargeRecalculation.CHANGES, null, List.of()));
    }

    /** Native queries are answered by the first registered SQL prefix they contain (last registration wins on a tie). */
    private void query(String sqlStart, List<?> result) {
        queries.add(0, new Object[]{sqlStart, result});
        when(em.createNativeQuery(anyString())).thenAnswer(i -> {
            String sql = i.getArgument(0);
            Query q = mock(Query.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.setMaxResults(anyInt())).thenReturn(q);
            List<?> rows = queries.stream().filter(e -> sql.contains((String) e[0])).map(e -> (List<?>) e[1]).findFirst().orElse(List.of());
            when(q.getResultList()).thenReturn(rows);
            return q;
        });
    }

    private static byte[] bytes(UUID id) {
        return TimeOrderedUuid.toBytes(id);
    }

    @Test
    void chargeDetailsAreStoredAsJson() {
        var parts = java.util.List.of(new com.courier.modules.shipment.application.ShipmentService.ChargePart(
                "FREIGHT", "Freight", new BigDecimal("60.00"), new BigDecimal("200.00")));
        org.assertj.core.api.Assertions.assertThat(ChargeRecalculationService.detailsJson(parts))
                .isEqualTo("[{\"code\":\"FREIGHT\",\"label\":\"Freight\",\"before\":60.00,\"after\":200.00}]");
        org.assertj.core.api.Assertions.assertThat(ChargeRecalculationService.detailsJson(java.util.List.of())).isNull();
        org.assertj.core.api.Assertions.assertThat(ChargeRecalculationService.detailsOf(ChargeRecalculationService.detailsJson(parts)))
                .isEqualTo(parts);
        org.assertj.core.api.Assertions.assertThat(ChargeRecalculationService.detailsOf(null)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(ChargeRecalculationService.detailsOf("not json")).isEmpty();
    }
}
