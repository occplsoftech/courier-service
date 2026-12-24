package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoicePaymentRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettings;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** QA 2026-12-21: IS001 (remove a shipment from a proforma), IS011 (charge breakup), IS017 (stamp), IS018 (invoice contact). */
class InvoiceQaFixesTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final CustomerInvoiceRepository invoices = mock(CustomerInvoiceRepository.class);
    private final CustomerInvoiceLineRepository lines = mock(CustomerInvoiceLineRepository.class);
    private final CustomerInvoiceSettingsRepository settings = mock(CustomerInvoiceSettingsRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final List<String> sqlSeen = new ArrayList<>();
    /** What the companies query answers (issuer); empty by default. */
    private List<Object[]> companyRow = List.of();
    /** What a proforma's refresh re-reads (its bookings as they are now); empty by default. */
    private List<Object[]> currentRows = List.of();
    private final com.courier.modules.shipment.application.ShipmentService shipments =
            mock(com.courier.modules.shipment.application.ShipmentService.class);
    private CustomerInvoiceGenerator generator;
    private CustomerBillingServiceImpl service;

    @BeforeEach
    void setUp() {
        EntityManager em = mock(EntityManager.class);
        when(em.createNativeQuery(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            sqlSeen.add(sql);
            Query q = mock(Query.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.getResultList()).thenAnswer(x -> sql.contains("mobile, email, website FROM companies") ? companyRow
                    : sql.contains("s.id IN (:ids)") ? currentRows
                    : sql.startsWith("SELECT mobile, customer_type") ? List.<Object[]>of(new Object[]{"9", "BUSINESS", "ACTIVE", "WEEKLY"})
                    : List.of());
            return q;
        });
        generator = new CustomerInvoiceGenerator(invoices, lines, audit, settings);
        ReflectionTestUtils.setField(generator, "em", em);
        service = new CustomerBillingServiceImpl(invoices, lines, mock(CustomerInvoicePaymentRepository.class), generator,
                mock(BillingCycleService.class), mock(InvoiceEmailSender.class), mock(FileStoragePort.class), audit, settings);
        ReflectionTestUtils.setField(service, "em", em);
        service.setShipmentService(shipments);
        when(settings.findForCompany(COMPANY)).thenReturn(Optional.empty());
        when(invoices.save(any())).thenAnswer(inv -> inv.getArgument(0));
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static CustomerInvoiceLine line(String number, String taxable) {
        BigDecimal t = new BigDecimal(taxable);
        return CustomerInvoiceLine.builder().shipmentId(UUID.randomUUID()).shipmentNumber(number).quantity(1)
                .actualWeight(new BigDecimal("2.000")).gstAmount(BigDecimal.ZERO).expenseAmount(BigDecimal.ZERO)
                .taxableAmount(t).amount(t).prepaid(false).build();
    }

    private CustomerInvoice proforma(List<CustomerInvoiceLine> on) {
        CustomerInvoice invoice = CustomerInvoice.builder().customerId(UUID.randomUUID()).invoiceNumber("PF/2026-27/0001")
                .invoiceDate(LocalDate.of(2026, 12, 21)).periodFrom(LocalDate.of(2026, 12, 1)).periodTo(LocalDate.of(2026, 12, 20))
                .totalAmount(BigDecimal.ZERO).prepaidAmount(BigDecimal.ZERO).build();
        on.forEach(l -> l.setInvoiceId(invoice.getId()));
        CustomerInvoiceGenerator.applyTotals(invoice, on, new CustomerInvoiceGenerator.TaxContext(new BigDecimal("18"), "27", "27", "MAHARASHTRA"));
        when(invoices.findByIdWithinCompany(invoice.getId(), COMPANY)).thenReturn(Optional.of(invoice));
        when(lines.findByInvoice(COMPANY, invoice.getId())).thenReturn(on);
        return invoice;
    }

    // ------------------------------------------------------------------ IS001

    @Test
    @DisplayName("IS001: a shipment taken off a proforma is soft-deleted and the totals and GST are worked out on the rest")
    void removeLineRecomputesTotals() {
        CustomerInvoiceLine keep = line("S1", "1000.00");
        CustomerInvoiceLine drop = line("S2", "500.00");
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(keep, drop)));
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("1770.00");

        service.removeLine(invoice.getId(), drop.getId());

        assertThat(drop.isDeleted()).isTrue();
        assertThat(keep.isDeleted()).isFalse();
        verify(lines).save(drop);
        assertThat(invoice.getShipmentsCount()).isEqualTo(1);
        assertThat(invoice.getTaxableAmount()).isEqualByComparingTo("1000.00");
        assertThat(invoice.getGstAmount()).isEqualByComparingTo("180.00");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("1180.00");
        verify(audit).record(eq(AuditAction.CUSTOMER_INVOICE_UPDATED), eq("CustomerInvoice"), eq(invoice.getId()),
                argThat((Map<String, Object> m) -> "S2".equals(m.get("removedShipment"))));
    }

    @Test
    @DisplayName("IS001: a removed shipment is unbilled again — the unbilled query skips deleted lines only")
    void unbilledIgnoresDeletedLines() {
        generator.unbilled(UUID.randomUUID(), LocalDate.of(2026, 12, 21));
        String unbilled = sqlSeen.stream().filter(s -> s.contains("NOT EXISTS")).findFirst().orElseThrow();
        assertThat(unbilled).contains("l.shipment_id = s.id AND l.deleted = 0");
    }

    @Test
    @DisplayName("IS001: refresh re-reads only the proforma's live lines, so a removed shipment does not come back")
    void refreshDoesNotReAddRemoved() {
        CustomerInvoiceLine keep = line("S1", "1000.00");
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(keep)));

        // Nothing answers the re-read here, so the refresh finds the booking gone; what matters is what it asked for.
        org.assertj.core.api.Assertions.catchThrowable(() -> generator.refresh(invoice));

        verify(lines).findByInvoice(COMPANY, invoice.getId());
        String current = sqlSeen.stream().filter(s -> s.contains("s.id IN (:ids)")).findFirst().orElseThrow();
        assertThat(current).doesNotContain("business_customer_id = :cid");
    }

    @Test
    @DisplayName("IS001: the last shipment cannot be removed; final invoices cannot be changed; an unknown line is 404")
    void removeLineRules() {
        CustomerInvoiceLine only = line("S1", "1000.00");
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(only)));
        assertThatThrownBy(() -> service.removeLine(invoice.getId(), only.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Cancel the proforma");
        assertThat(only.isDeleted()).isFalse();

        assertThatThrownBy(() -> service.removeLine(invoice.getId(), UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);

        CustomerInvoiceLine a = line("A", "10.00"), b = line("B", "10.00");
        CustomerInvoice fin = proforma(new ArrayList<>(List.of(a, b)));
        fin.approve(null);
        assertThatThrownBy(() -> service.removeLine(fin.getId(), b.getId()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("final invoice");
        verify(lines, never()).save(b);
    }

    // ------------------------------------------------------------------ IS015

    /** A refresh's row for a booking: as {@code CustomerInvoiceGenerator}'s SELECT reads it. */
    private static Object[] bookingRow(UUID shipmentId, String number, String consignee, String taxable, String gst) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(16);
        b.putLong(shipmentId.getMostSignificantBits()).putLong(shipmentId.getLeastSignificantBits());
        BigDecimal t = new BigDecimal(taxable), g = new BigDecimal(gst);
        return new Object[]{b.array(), number, java.sql.Timestamp.valueOf("2026-12-20 10:00:00"), consignee, "411001", 2,
                new BigDecimal("7.000"), "Credit", "TO_PAY", g, t.add(g), BigDecimal.ZERO, null, "PUNE", "SURFACE",
                t, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
    }

    @Test
    @DisplayName("IS015: editing a proforma line changes the booking, then the line and the totals follow it")
    void editLineBookingUpdatesBookingThenProforma() {
        CustomerInvoiceLine keep = line("S1", "1000.00");
        CustomerInvoiceLine edit = line("S2", "500.00");
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(keep, edit)));
        var change = new com.courier.modules.shipment.application.ShipmentService.InvoiceBookingEdit("Ravi Traders", null,
                new BigDecimal("7"), 2, null, null);
        // The booking as it is after the edit: consignee, weight and a new taxable value of 600.
        currentRows = List.of(bookingRow(keep.getShipmentId(), "S1", "C", "1000.00", "180.00"),
                bookingRow(edit.getShipmentId(), "S2", "Ravi Traders", "600.00", "108.00"));

        service.editLineBooking(invoice.getId(), edit.getId(), change);

        verify(shipments).editFromInvoice(edit.getShipmentId(), "PF/2026-27/0001", change);
        assertThat(edit.getConsignee()).isEqualTo("Ravi Traders");
        assertThat(edit.getActualWeight()).isEqualByComparingTo("7");
        assertThat(edit.getQuantity()).isEqualTo(2);
        assertThat(invoice.getTaxableAmount()).isEqualByComparingTo("1600.00");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("1888.00");
        verify(audit).record(eq(AuditAction.CUSTOMER_INVOICE_UPDATED), eq("CustomerInvoice"), eq(invoice.getId()),
                argThat((Map<String, Object> m) -> "S2".equals(m.get("editedShipment")) && "1888.00".equals(m.get("total"))));
    }

    @Test
    @DisplayName("IS015: a final invoice's bookings are not edited from it; an unknown line is 404")
    void editLineBookingRules() {
        CustomerInvoiceLine a = line("A", "10.00"), b = line("B", "10.00");
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(a, b)));
        var change = new com.courier.modules.shipment.application.ShipmentService.InvoiceBookingEdit("X", null, null, null, null, null);
        assertThatThrownBy(() -> service.editLineBooking(invoice.getId(), UUID.randomUUID(), change))
                .isInstanceOf(ResourceNotFoundException.class);
        invoice.approve(null);
        assertThatThrownBy(() -> service.editLineBooking(invoice.getId(), b.getId(), change))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("final invoice");
        verify(shipments, never()).editFromInvoice(any(), any(), any());
    }

    @Test
    @DisplayName("IS011: the invoice reads fuel and FOV with a zone card's own (kept apart on the booking, V285)")
    void breakupReadsCardFuelAndFov() {
        generator.current(List.of(UUID.randomUUID()));
        String current = sqlSeen.stream().filter(s -> s.contains("s.id IN (:ids)")).findFirst().orElseThrow();
        assertThat(current).contains("sc.fuel_charge + COALESCE(sc.card_fuel_charge, 0)")
                .contains("sc.insurance_charge + COALESCE(sc.card_fov_charge, 0)");
    }

    // ------------------------------------------------------------------ IS011

    private static CustomerInvoiceGenerator.Unbilled unbilled(String taxable, CustomerInvoiceGenerator.Breakup b) {
        BigDecimal t = new BigDecimal(taxable);
        BigDecimal gst = t.multiply(new BigDecimal("0.18")).setScale(2, java.math.RoundingMode.HALF_UP);
        return new CustomerInvoiceGenerator.Unbilled(UUID.randomUUID(), "S1", LocalDate.of(2026, 12, 20), "C", "411001", 1,
                new BigDecimal("5.000"), "Credit", false, gst, t.add(gst), BigDecimal.ZERO.setScale(2), null, "PUNE", "SURFACE", b);
    }

    private static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    @Test
    @DisplayName("IS011: each line keeps freight, docket, mathadi, packing, fuel, FOV, ODA and the rest as Other, adding up to the taxable value")
    void breakupAddsUp() {
        CustomerInvoiceLine l = CustomerInvoiceGenerator.fill(CustomerInvoiceLine.builder().build(), unbilled("500.00",
                new CustomerInvoiceGenerator.Breakup(d("300.00"), d("50.00"), d("20.00"), d("30.00"), d("30.00"), d("10.00"), d("40.00"))));

        assertThat(l.getFreightCharge()).isEqualByComparingTo("300");
        assertThat(l.getDocketCharge()).isEqualByComparingTo("50");
        assertThat(l.getMathadiCharge()).isEqualByComparingTo("20");
        assertThat(l.getPackingCharge()).isEqualByComparingTo("30");
        assertThat(l.getFuelCharge()).isEqualByComparingTo("30");
        assertThat(l.getFovCharge()).isEqualByComparingTo("10");
        assertThat(l.getOdaCharge()).isEqualByComparingTo("40");
        assertThat(l.getOtherCharge()).isEqualByComparingTo("20.00");
    }

    @Test
    @DisplayName("IS011: an older booking without docket/mathadi/packing shows its handling under Other; no charge row = no breakup")
    void olderBookingsFoldIntoOther() {
        CustomerInvoiceLine l = CustomerInvoiceGenerator.fill(CustomerInvoiceLine.builder().build(), unbilled("500.00",
                new CustomerInvoiceGenerator.Breakup(d("300.00"), null, null, null, d("0.00"), d("0.00"), d("0.00"))));
        assertThat(l.getDocketCharge()).isNull();
        assertThat(l.getOtherCharge()).isEqualByComparingTo("200.00");

        CustomerInvoiceLine none = CustomerInvoiceGenerator.fill(CustomerInvoiceLine.builder().build(), unbilled("500.00", null));
        assertThat(none.getFreightCharge()).isNull();
        assertThat(none.getOtherCharge()).isNull();
        assertThat(none.getTaxableAmount()).isEqualByComparingTo("500.00");
    }

    /** A booking row whose net amount was rounded: freight 770 + Other 150, GST 18%, the net rounded by {@code roundOff}. */
    private static Object[] roundedRow(UUID id, String mode, String roundOff) {
        Object[] row = java.util.Arrays.copyOf(bookingRow(id, "S1", "C", "920.00", "165.60"), 23);
        row[8] = mode;
        row[10] = new BigDecimal("1085.60").add(new BigDecimal(roundOff));
        row[15] = new BigDecimal("770.00");
        row[22] = new BigDecimal(roundOff);
        return row;
    }

    private CustomerInvoiceLine lineOf(Object[] row) {
        currentRows = List.<Object[]>of(row);
        return CustomerInvoiceGenerator.fill(CustomerInvoiceLine.builder().build(),
                generator.current(List.of(UUID.randomUUID())).get(0));
    }

    @Test
    @DisplayName("a booking's rupee rounding is not billed as a charge: typed Other 150 stays 150.00, up or down")
    void bookingRoundOffIsNotTaxable() {
        for (String roundOff : List.of("0.40", "-0.60", "0.00", "4.40")) {
            CustomerInvoiceLine l = lineOf(roundedRow(UUID.randomUUID(), "TO_PAY", roundOff));
            assertThat(l.getOtherCharge()).as(roundOff).isEqualByComparingTo("150.00");
            assertThat(l.getTaxableAmount()).as(roundOff).isEqualByComparingTo("920.00");
        }
        assertThat(sqlSeen).anyMatch(q -> q.contains("sc.round_off"));
    }

    @Test
    @DisplayName("a remainder too big to be rounding (portal booking) and a counter-paid booking's rounding stay billed")
    void realRemainderAndPaidRoundingStay() {
        assertThat(lineOf(roundedRow(UUID.randomUUID(), "TO_PAY", "40.00")).getTaxableAmount()).isEqualByComparingTo("960.00");
        assertThat(lineOf(roundedRow(UUID.randomUUID(), "PAID", "0.40")).getTaxableAmount()).isEqualByComparingTo("920.40");
    }

    @Test
    @DisplayName("IS011: the invoice query reads the charge columns from shipment_charges")
    void selectReadsBreakup() {
        generator.unbilled(UUID.randomUUID(), LocalDate.of(2026, 12, 21));
        String unbilled = sqlSeen.stream().filter(s -> s.contains("NOT EXISTS")).findFirst().orElseThrow();
        assertThat(unbilled).contains("sc.freight, sc.docket_charge, sc.mathadi_charge, sc.packing_charge, "
                + "sc.fuel_charge + COALESCE(sc.card_fuel_charge, 0), sc.insurance_charge + COALESCE(sc.card_fov_charge, 0), "
                + "sc.oda_charge");
    }

    @Test
    @DisplayName("IS011: the e-mail lists a line's non-zero charges")
    void emailBreakup() {
        CustomerInvoiceLine l = CustomerInvoiceLine.builder().freightCharge(d("300.00")).docketCharge(d("50.00"))
                .mathadiCharge(null).packingCharge(BigDecimal.ZERO).fuelCharge(d("12.50")).fovCharge(BigDecimal.ZERO)
                .odaCharge(BigDecimal.ZERO).otherCharge(BigDecimal.ZERO).build();
        assertThat(InvoiceEmailSender.breakup(l)).contains("Freight 300.00 · Docket 50.00 · Fuel 12.50")
                .doesNotContain("Mathadi").doesNotContain("Other");
        assertThat(InvoiceEmailSender.breakup(CustomerInvoiceLine.builder().build())).isEmpty();
    }

    // ------------------------------------------------------------------ IS017 / IS018

    @Test
    @DisplayName("IS017: a PNG stamp is stored as a data URL on the invoice settings; anything else is refused")
    void stampUpload() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
        var view = service.uploadStamp(png);
        assertThat(view.stampDataUrl()).startsWith("data:image/png;base64,");
        verify(settings).save(argThat(s -> s.getStampDataUrl() != null && COMPANY.equals(s.getCompanyId())));
        verify(audit).record(eq(AuditAction.CUSTOMER_INVOICE_SETTINGS_UPDATED), eq("CustomerInvoiceSettings"), any(),
                argThat((Map<String, Object> m) -> "uploaded".equals(m.get("stamp"))));

        assertThatThrownBy(() -> service.uploadStamp("<svg/>".getBytes()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("stamp must be a PNG, JPEG or WebP");
        assertThatThrownBy(() -> service.uploadStamp(new byte[150 * 1024 + 1]))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("stamp is larger than 150 KB");
    }

    @Test
    @DisplayName("IS017: removing the stamp clears it")
    void stampRemove() {
        CustomerInvoiceSettings s = new CustomerInvoiceSettings();
        s.setStampDataUrl("data:image/png;base64,AAAA");
        when(settings.findForCompany(COMPANY)).thenReturn(Optional.of(s));
        assertThat(service.removeStamp().stampDataUrl()).isNull();
        assertThat(s.getStampDataUrl()).isNull();
    }

    @Test
    @DisplayName("IS018: the invoice's own phone / e-mail / website win over the company profile's; the stamp goes on the issuer")
    void issuerContactFromInvoiceSettings() {
        companyRow = List.<Object[]>of(new Object[]{"OCCPL", "Pune", "27AAAAA0000A1Z5", "AAAAA0000A", "MAHARASHTRA",
                "9000000000", "info@company.test", "company.test"});
        CustomerInvoiceSettings s = new CustomerInvoiceSettings();
        s.setInvoicePhone("8000000000");
        s.setInvoiceEmail("accounts@company.test");
        s.setStampDataUrl("data:image/png;base64,AAAA");
        when(settings.findForCompany(COMPANY)).thenReturn(Optional.of(s));
        CustomerInvoice invoice = proforma(new ArrayList<>(List.of(line("S1", "10.00"))));

        var issuer = service.get(invoice.getId()).issuer();

        assertThat(issuer.phone()).isEqualTo("8000000000");
        assertThat(issuer.email()).isEqualTo("accounts@company.test");
        assertThat(issuer.website()).isEqualTo("company.test");
        assertThat(issuer.stampDataUrl()).isEqualTo("data:image/png;base64,AAAA");
    }

    @Test
    @DisplayName("IS018: the invoice contact fields are saved with the settings (blank = the company profile's)")
    void settingsSaveContact() {
        when(invoices.maxSeriesNo(any(), anyString())).thenReturn(null);
        var in = new CustomerBillingService.InvoiceSettingsView(1, null, 0, null, null, null, null, null, null, null, null, null,
                " 8000000000 ", "accounts@company.test", "  ", null);
        var out = service.updateSettings(in);
        assertThat(out.invoicePhone()).isEqualTo("8000000000");
        assertThat(out.invoiceEmail()).isEqualTo("accounts@company.test");
        assertThat(out.invoiceWebsite()).isNull();
        verify(audit).record(eq(AuditAction.CUSTOMER_INVOICE_SETTINGS_UPDATED), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("removing a proforma line is open to the Company Admin and to the billing-update permission only")
    void removeLineGuard() {
        Class<?> svc = CustomerBillingServiceImpl.class;
        assertThat(com.courier.testsupport.PreAuthorizeProbe.allows(svc, "removeLine",
                java.util.Set.of(com.courier.shared.security.Roles.COMPANY_ADMIN), java.util.Set.of())).isTrue();
        assertThat(com.courier.testsupport.PreAuthorizeProbe.allows(svc, "removeLine",
                java.util.Set.of("BRANCH_MANAGER"), java.util.Set.of("CUSTOMER_BILLING_UPDATE"))).isTrue();
        assertThat(com.courier.testsupport.PreAuthorizeProbe.allows(svc, "removeLine",
                java.util.Set.of("BRANCH_MANAGER"), java.util.Set.of("CUSTOMER_BILLING_READ"))).isFalse();
    }
}
