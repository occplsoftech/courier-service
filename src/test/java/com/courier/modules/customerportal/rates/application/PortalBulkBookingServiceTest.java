package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.rates.application.RateComparisonService.BulkQuote;
import com.courier.modules.customerportal.rates.application.RateComparisonService.OptionView;
import com.courier.modules.customerportal.rates.application.RateComparisonService.QuoteView;
import com.courier.modules.customerportal.rates.domain.RateQuoteOption;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PortalBulkBookingServiceTest {

    private static PortalBulkBookingService svc(RateComparisonService comparison, PortalBookingService booking) {
        return svc(comparison, booking, null);
    }

    private static PortalBulkBookingService svc(RateComparisonService comparison, PortalBookingService booking,
                                                com.courier.modules.customer.domain.CustomerPaymentMode mode) {
        var resolver = mock(com.courier.modules.customerportal.application.CurrentCustomerResolver.class);
        var customers = mock(com.courier.modules.customer.application.CustomerPortalLookup.class);
        var acting = new com.courier.modules.customerportal.application.ActingCustomer(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        when(resolver.require()).thenReturn(acting);
        var customer = com.courier.modules.customer.domain.Customer.builder().companyName("Acme").contactPerson("Meera Shah").mobile("9800000001")
                .defaultPaymentMode(mode).build();
        when(customers.findActiveBusinessCustomer(any(), any())).thenReturn(java.util.Optional.of(customer));
        var book = mock(com.courier.modules.customer.application.CustomerPortalAddressBook.class);
        when(book.list(any(), any())).thenReturn(List.of(new com.courier.modules.customer.application.CustomerPortalAddressBook.PortalAddress(
                UUID.randomUUID(), "OFFICE", "BOTH", "12 MG Road", "Pune", null, "411001", true, false, 0L)));
        var pins = mock(com.courier.modules.master.application.PincodeService.class);
        when(pins.geography("400001")).thenReturn(java.util.Optional.of(
                new com.courier.modules.master.application.PincodeGeography("400001", "Fort", "Mumbai", "Mumbai", "Maharashtra")));
        when(pins.geography("411001")).thenReturn(java.util.Optional.of(
                new com.courier.modules.master.application.PincodeGeography("411001", "Camp", "Pune", "Pune", "Maharashtra")));
        return new PortalBulkBookingService(comparison, booking, resolver, customers, book, pins);
    }

    private static RateQuoteOption option(String provider, String service, String total) {
        return RateQuoteOption.builder().providerCode(provider).serviceCode(service).availability("AVAILABLE")
                .providerQuoteRef("OCCPL_BUSINESS_RATE".equals(service) || service.startsWith("OCCPL_BR_") ? "BUSINESS_RATE" : null)
                .totalAmount(new BigDecimal(total)).build();
    }

    @Test
    void businessRateWinsEvenWhenAnotherCourierIsCheaper() {
        RateQuoteOption business = option("OCCPL_NETWORK", "OCCPL_BUSINESS_RATE", "300");
        RateQuoteOption cheaper = option("DELHIVERY", "SURFACE", "200");
        assertThat(RateComparisonService.chooseForBulk(List.of(cheaper, business))).isSameAs(business);
    }

    @Test
    void severalBusinessRatesPickTheCheapestOfThem() {
        RateQuoteOption air = option("OCCPL_NETWORK", "OCCPL_BR_AIR", "900");
        RateQuoteOption surface = option("OCCPL_NETWORK", "OCCPL_BR_SURFACE", "300");
        RateQuoteOption cheaperCourier = option("DELHIVERY", "SURFACE", "100");
        assertThat(RateComparisonService.chooseForBulk(List.of(air, cheaperCourier, surface))).isSameAs(surface);
    }

    @Test
    void withoutBusinessRateTheCheapestIsChosen() {
        RateQuoteOption tariff = option("OCCPL_NETWORK", "OCCPL_EXPRESS", "300");
        RateQuoteOption cheaper = option("DELHIVERY", "SURFACE", "200");
        assertThat(RateComparisonService.chooseForBulk(List.of(tariff, cheaper))).isSameAs(cheaper);
        assertThat(RateComparisonService.chooseForBulk(List.of())).isNull();
    }

    private static BulkQuote quote(String provider) {
        UUID quote = UUID.randomUUID(), opt = UUID.randomUUID();
        OptionView o = new OptionView(opt, provider, "Courier", "Standard", "SURFACE", null, null,
                new BigDecimal("2.5"), BigDecimal.TEN, BigDecimal.ONE, null, null, BigDecimal.ONE, new BigDecimal("295"), "INR", List.of(), Instant.now());
        QuoteView view = new QuoteView(quote, "OPEN", Instant.now(), "411001", "400001", new BigDecimal("2.5"), BigDecimal.ONE, 1,
                BigDecimal.TEN, "PREPAID", List.of(o), List.of());
        return new BulkQuote(view, opt, "BUSINESS_RATE");
    }

    private static java.util.Map<String, String> row(String mode) {
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "Ravi"); f.put("Delivery Phone", "9800000002"); f.put("Delivery Address", "5 Park Street");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "2"); f.put("Payment Mode (PREPAID/COD/TOPAY)", mode);
        return f;
    }

    @Test
    void anOccplRowThatWillNotGetANumberIsWarnedButStaysBookable() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));
        ShipmentNumberCheck check = mock(ShipmentNumberCheck.class);
        service.setNumberCheck(check);
        when(comparison.compareForBulk(any())).thenReturn(quote("OCCPL_NETWORK"));
        when(check.whyNoShipmentNumber(any(), any(), org.mockito.ArgumentMatchers.eq("411001"), org.mockito.ArgumentMatchers.eq("COD"), any()))
                .thenReturn(java.util.Optional.of("pickup pincode 411001 is not mapped to a branch, and no home branch is set for this customer"));

        var warned = service.checkRow(2, row("COD"));
        assertThat(warned.ok()).isTrue();
        assertThat(warned.warning()).startsWith("No shipment number at booking: pickup pincode 411001 is not mapped")
                .contains("pickup request");

        when(check.whyNoShipmentNumber(any(), any(), any(), org.mockito.ArgumentMatchers.eq("PREPAID"), any()))
                .thenReturn(java.util.Optional.empty());
        assertThat(service.checkRow(3, row("PREPAID")).warning()).isNull();
    }

    @Test
    void aRowBookedWithoutAShipmentNumberKeepsTheReason() {
        PortalBookingService booking = mock(PortalBookingService.class);
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), booking);
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID(), o = UUID.randomUUID();
        String why = "Pickup PU-6 requested; no shipment number yet (pickup pincode 411001 is not mapped to a branch, and no home "
                + "branch is set for this customer). The branch issues it when the parcel is collected and booked.";
        when(booking.book(org.mockito.ArgumentMatchers.eq(q1), any(), any())).thenReturn(new PortalBookingService.BookingView(
                UUID.randomUUID(), q1, o, "BOOKED", "OCCPL_NETWORK", "OCCPL", BigDecimal.TEN, "INR", "PU-5", "OCCPL00130001",
                false, "Shipment OCCPL00130001 booked.", Instant.now(), Instant.now()));
        when(booking.book(org.mockito.ArgumentMatchers.eq(q2), any(), any())).thenReturn(new PortalBookingService.BookingView(
                UUID.randomUUID(), q2, o, "BOOKED", "OCCPL_NETWORK", "OCCPL", BigDecimal.TEN, "INR", "PU-6", null,
                false, why, Instant.now(), Instant.now()));

        var results = service.book(List.of(new PortalBulkBookingService.BookItem(2, q1, o), new PortalBulkBookingService.BookItem(3, q2, o)));

        assertThat(results.get(0).booked()).isTrue();
        assertThat(results.get(0).awb()).isEqualTo("OCCPL00130001");
        assertThat(results.get(0).message()).isEqualTo("Booked");
        assertThat(results.get(1).booked()).isTrue();
        assertThat(results.get(1).awb()).isNull();
        assertThat(results.get(1).reference()).isEqualTo("PU-6");
        assertThat(results.get(1).message()).isEqualTo(why);
    }

    @Test
    void otherCouriersAndFailingChecksGetNoWarning() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));
        ShipmentNumberCheck check = mock(ShipmentNumberCheck.class);
        service.setNumberCheck(check);

        when(comparison.compareForBulk(any())).thenReturn(quote("DELHIVERY"));
        assertThat(service.checkRow(2, row("PREPAID")).warning()).isNull();
        org.mockito.Mockito.verifyNoInteractions(check);

        when(comparison.compareForBulk(any())).thenReturn(quote("OCCPL_NETWORK"));
        when(check.whyNoShipmentNumber(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));
        var row = service.checkRow(3, row("PREPAID"));
        assertThat(row.ok()).isTrue();
        assertThat(row.warning()).isNull();
    }

    @Test
    void templateRoundTripsAndBadRowsAreReportedNotThrown() throws Exception {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBookingService booking = mock(PortalBookingService.class);
        PortalBulkBookingService service = svc(comparison, booking);
        UUID quote = UUID.randomUUID(), opt = UUID.randomUUID();
        OptionView o = new OptionView(opt, "OCCPL_NETWORK", "OCCPL Network", "OCCPL Standard", "SURFACE", null, null,
                new BigDecimal("2.5"), BigDecimal.TEN, BigDecimal.ONE, null, null, BigDecimal.ONE, new BigDecimal("295"), "INR", List.of(), Instant.now());
        QuoteView view = new QuoteView(quote, "OPEN", Instant.now(), "411001", "400001", new BigDecimal("2.5"), BigDecimal.ONE, 1,
                BigDecimal.TEN, "PREPAID", List.of(o), List.of());
        when(comparison.compareForBulk(any())).thenReturn(new BulkQuote(view, opt, "BUSINESS_RATE"));

        var preview = service.preview(new ByteArrayInputStream(service.template()));
        assertThat(preview.rows()).hasSize(1);
        assertThat(preview.rows().get(0).ok()).isTrue();
        assertThat(preview.rows().get(0).row()).isEqualTo(2);
        assertThat(preview.rows().get(0).basis()).isEqualTo("BUSINESS_RATE");
        assertThat(preview.okTotal()).isEqualByComparingTo("295");
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pickup().name()).isEqualTo("Meera Shah");
        assertThat(cap.getValue().pickup().phone()).isEqualTo("9800000001");
        assertThat(cap.getValue().pickup().address()).isEqualTo("12 MG Road, Pune");
        assertThat(cap.getValue().pickup().pincode()).isEqualTo("411001");
        assertThat(cap.getValue().pkg().declaredValue()).isEqualByComparingTo("2000");
        assertThat(cap.getValue().delivery().city()).isEqualTo("Mumbai");
        assertThat(cap.getValue().delivery().state()).isEqualTo("Maharashtra");
        assertThat(cap.getValue().pkg().length()).isEqualByComparingTo("10");
        assertThat(cap.getValue().pkg().breadth()).isEqualByComparingTo("10");
        assertThat(cap.getValue().pkg().height()).isEqualByComparingTo("10");
    }

    @Test
    void templateHasAnOptionalUCodeColumnThatReachesTheQuote() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()))) {
            var head = wb.getSheetAt(0).getRow(0);
            java.util.List<String> names = new java.util.ArrayList<>();
            head.forEach(c -> names.add(c.getStringCellValue()));
            assertThat(names).contains("U Code");
        }
        RateComparisonService comparison = mock(RateComparisonService.class);
        service = svc(comparison, mock(PortalBookingService.class));
        java.util.Map<String, String> f = row();
        f.put("U Code", "  DLC-778899 ");
        service.checkRow(2, f);
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pkg().ucode()).isEqualTo("DLC-778899");
    }

    @Test
    void blankUCodeIsNullAndTooLongIsARowError() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));
        service.checkRow(2, row());
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pkg().ucode()).isNull();

        java.util.Map<String, String> f = row();
        f.put("U Code", "X".repeat(51));
        var bad = service.checkRow(3, f);
        assertThat(bad.ok()).isFalse();
        assertThat(bad.error()).contains("U Code");
        assertThat(bad.fields()).containsEntry("U Code", "X".repeat(51));
    }

    private static java.util.Map<String, String> row() {
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "Ravi"); f.put("Delivery Phone", "9800000002"); f.put("Delivery Address", "5 Park Street");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "2");
        return f;
    }

    @Test
    void installationColumnAsksForInstallationAndRefusesOtherValues() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()))) {
            var head = wb.getSheetAt(0).getRow(0);
            java.util.List<String> names = new java.util.ArrayList<>();
            head.forEach(c -> names.add(c.getStringCellValue()));
            assertThat(names).contains("Installation Required (YES/NO)");
        }
        RateComparisonService comparison = mock(RateComparisonService.class);
        service = svc(comparison, mock(PortalBookingService.class));
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "Ravi"); f.put("Delivery Phone", "9800000002"); f.put("Delivery Address", "5 Park Street");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "2"); f.put("Installation Required (YES/NO)", "yes");
        service.checkRow(2, f);
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().installationRequired()).isTrue();

        f.put("Installation Required (YES/NO)", "maybe");
        var bad = service.checkRow(3, f);
        assertThat(bad.ok()).isFalse();
        assertThat(bad.error()).contains("YES or NO");
    }

    @Test
    void shipmentNoColumnIsUsedAndChecked() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()))) {
            var head = wb.getSheetAt(0).getRow(0);
            assertThat(head.getCell(head.getLastCellNum() - 1).getStringCellValue()).isEqualTo("Shipment No");
        }
        RateComparisonService comparison = mock(RateComparisonService.class);
        service = svc(comparison, mock(PortalBookingService.class));
        var shipments = mock(com.courier.modules.shipment.application.ShipmentService.class);
        when(shipments.isShipmentNumberInUse(any(), org.mockito.ArgumentMatchers.eq("PUN-9001"))).thenReturn(true);
        service.setShipments(shipments);

        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "Ravi"); f.put("Delivery Phone", "9800000002"); f.put("Delivery Address", "5 Park Street");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "2"); f.put("Shipment No", " VIWA/0001 ");
        service.checkRow(2, f);
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pkg().shipmentNumber()).isEqualTo("VIWA/0001");

        f.put("Shipment No", "PUN-9001");
        assertThat(service.checkRow(3, f).error()).contains("already in use");
        f.put("Shipment No", "AB 12");
        assertThat(service.checkRow(4, f).error()).contains("letters, digits");
        f.put("Shipment No", "X".repeat(31));
        assertThat(service.checkRow(5, f).error()).contains("at most 30");
    }

    @Test
    void theSameShipmentNoOnTwoRowsFailsTheSecond() throws Exception {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));
        byte[] sheet;
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()));
             var out = new java.io.ByteArrayOutputStream()) {
            var s = wb.getSheetAt(0);
            var head = s.getRow(0);
            int col = head.getLastCellNum() - 1;
            s.getRow(1).createCell(col).setCellValue("VIWA-1");
            var copy = s.createRow(2);
            for (int i = 0; i < head.getLastCellNum(); i++) {
                var c = s.getRow(1).getCell(i);
                copy.createCell(i).setCellValue(c == null ? "" : new org.apache.poi.ss.usermodel.DataFormatter().formatCellValue(c));
            }
            copy.getCell(col).setCellValue("viwa-1");
            wb.write(out);
            sheet = out.toByteArray();
        }

        var preview = service.preview(new ByteArrayInputStream(sheet));

        assertThat(preview.rows()).hasSize(2);
        assertThat(preview.rows().get(1).ok()).isFalse();
        assertThat(preview.rows().get(1).error()).contains("earlier row");
        assertThat(preview.rows().get(1).fields()).containsEntry("Shipment No", "viwa-1");
        org.mockito.Mockito.verify(comparison, org.mockito.Mockito.times(1)).compareForBulk(any());
    }

    @Test
    void packageDescriptionColumnIsWhatIsInTheParcelAndOldContentsSheetsStillWork() throws Exception {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));
        byte[] old;
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()));
             var out = new java.io.ByteArrayOutputStream()) {
            var head = wb.getSheetAt(0).getRow(0);
            int col = -1;
            for (var c : head) {
                if (c.getStringCellValue().equals("Package Description")) col = c.getColumnIndex();
            }
            assertThat(col).isNotNegative();
            head.getCell(col).setCellValue("Contents");            // a sheet made from the older template
            wb.getSheetAt(0).getRow(1).getCell(col).setCellValue("Ball");
            wb.write(out);
            old = out.toByteArray();
        }

        var preview = service.preview(new ByteArrayInputStream(old));

        assertThat(preview.rows()).hasSize(1);
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pkg().contents()).isEqualTo("Ball");
        assertThat(preview.rows().get(0).fields()).containsEntry("Package Description", "Ball");
    }

    private static java.util.Map<String, String> creditRow(String mode) {
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "HL Enterprises"); f.put("Delivery Phone", "9763658325"); f.put("Delivery Address", "Rasta Peth");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "1"); f.put("Payment Mode (PREPAID/COD/TOPAY)", mode);
        return f;
    }

    @Test
    void creditCustomerMayWriteCreditOrTbbAndIsBilledOnInvoice() {
        for (String mode : new String[]{"CREDIT", "tbb"}) {
            RateComparisonService comparison = mock(RateComparisonService.class);
            PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class),
                    com.courier.modules.customer.domain.CustomerPaymentMode.CREDIT);
            var row = service.checkRow(2, creditRow(mode));
            var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
            org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
            // booked like PREPAID: for a Credit customer that is never the wallet, it is billed on the invoice
            assertThat(cap.getValue().pkg().paymentMode()).isEqualTo("PREPAID");
            assertThat(row.paymentMode()).isEqualTo(mode.toUpperCase());
        }
    }

    @Test
    void creditOrTbbIsRefusedForACustomerNotOnCredit() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class),
                com.courier.modules.customer.domain.CustomerPaymentMode.PAID);
        var row = service.checkRow(2, creditRow("CREDIT"));
        assertThat(row.ok()).isFalse();
        assertThat(row.error()).contains("only for credit accounts");
        org.mockito.Mockito.verify(comparison, org.mockito.Mockito.never()).compareForBulk(any());
    }

    /** The same service with this address book (and the 400001 / 411001 pincode master of {@link #svc}). */
    private static PortalBulkBookingService withPickup(RateComparisonService comparison,
                                                       com.courier.modules.customer.application.CustomerPortalAddressBook.PortalAddress... addresses) {
        PortalBulkBookingService base = svc(comparison, mock(PortalBookingService.class));
        try {
            var f = PortalBulkBookingService.class.getDeclaredField("addressBook");
            f.setAccessible(true);
            var book = mock(com.courier.modules.customer.application.CustomerPortalAddressBook.class);
            when(book.list(any(), any())).thenReturn(List.of(addresses));
            f.set(base, book);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return base;
    }

    private static com.courier.modules.customer.application.CustomerPortalAddressBook.PortalAddress address(
            String line1, String pincode, boolean defaultPickup) {
        return new com.courier.modules.customer.application.CustomerPortalAddressBook.PortalAddress(UUID.randomUUID(), "OFFICE", "BOTH",
                line1, null, null, pincode, defaultPickup, false, 0L);
    }

    private static java.util.Map<String, String> anyRow() {
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "Ravi"); f.put("Delivery Phone", "9800000002"); f.put("Delivery Address", "5 Park Street");
        f.put("Delivery Pincode", "400001"); f.put("Weight (kg)", "2");
        return f;
    }

    @Test
    void theDefaultPickupAddressIsUsedWithItsCityAndState() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        withPickup(comparison, address("Other place", "400001", false), address("12 MG Road", "411001", true)).checkRow(2, anyRow());
        var cap = org.mockito.ArgumentCaptor.forClass(RateComparisonService.CompareCommand.class);
        org.mockito.Mockito.verify(comparison).compareForBulk(cap.capture());
        assertThat(cap.getValue().pickup().address()).isEqualTo("12 MG Road");
        assertThat(cap.getValue().pickup().pincode()).isEqualTo("411001");
        assertThat(cap.getValue().pickup().city()).isEqualTo("Pune");
        assertThat(cap.getValue().pickup().state()).isEqualTo("Maharashtra");
    }

    @Test
    void anIncompleteOrMissingDefaultPickupAddressRefusesTheSheet() {
        RateComparisonService comparison = mock(RateComparisonService.class);
        // no address marked default pickup: another address is not used instead
        assertThatThrownBy(() -> withPickup(comparison, address("12 MG Road", "411001", false)).checkRow(2, anyRow()))
                .hasMessageContaining("Set a default pickup address");
        // no Address Line 1
        assertThatThrownBy(() -> withPickup(comparison, address(" ", "411001", true)).checkRow(2, anyRow()))
                .hasMessageContaining("missing Address Line 1");
        // a pincode the master does not know gives no city or state
        assertThatThrownBy(() -> withPickup(comparison, address("12 MG Road", "999999", true)).checkRow(2, anyRow()))
                .hasMessageContaining("missing City, State");
        // not a 6-digit pincode
        assertThatThrownBy(() -> withPickup(comparison, address("12 MG Road", "4110", true)).checkRow(2, anyRow()))
                .hasMessageContaining("Pincode");
        org.mockito.Mockito.verify(comparison, org.mockito.Mockito.never()).compareForBulk(any());
    }

    /** The template filled with this many good rows; the last one repeats row 2's Shipment No. */
    private static byte[] longSheet(PortalBulkBookingService service, int rows) throws Exception {
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.template()));
             var out = new java.io.ByteArrayOutputStream()) {
            var sheet = wb.getSheetAt(0);
            var sample = sheet.getRow(1);
            for (int i = 1; i <= rows; i++) {
                var r = i == 1 ? sample : sheet.createRow(i);
                for (int c = 0; c < sample.getLastCellNum() && i > 1; c++) {
                    r.createCell(c).setCellValue(sample.getCell(c).getStringCellValue());
                }
                r.getCell(11).setCellValue(i == rows ? "SN-1" : "SN-" + i);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void aSheetOfAnyLengthIsReadWithoutPricingIt() throws Exception {
        RateComparisonService comparison = mock(RateComparisonService.class);
        PortalBulkBookingService service = svc(comparison, mock(PortalBookingService.class));

        var rows = service.readSheet(new ByteArrayInputStream(longSheet(service, 2500)));

        assertThat(rows).hasSize(2500);
        assertThat(rows.get(0).row()).isEqualTo(2);
        assertThat(rows.get(0).fields()).containsEntry("Delivery Name", "Ravi Kumar").containsEntry("Shipment No", "SN-1");
        assertThat(rows.subList(0, 2499)).allMatch(r -> r.error() == null);
        assertThat(rows.get(2499).error()).isEqualTo("Shipment No SN-1 is used on an earlier row of this sheet.");
        org.mockito.Mockito.verifyNoInteractions(comparison);
    }

    @Test
    void pricingAWholeSheetInOneRequestStaysLimited() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        byte[] sheet = longSheet(service, 101);
        assertThatThrownBy(() -> service.preview(new ByteArrayInputStream(sheet))).hasMessageContaining("more than 100");
    }

    @Test
    void resultsOfALongSheetCanBeDownloaded() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        var lines = java.util.stream.IntStream.range(2, 2502)
                .mapToObj(i -> new PortalBulkBookingService.ResultLine(i, "R" + i, true, "A" + i, "B" + i, "Booked")).toList();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(service.resultsSheet(lines)))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isEqualTo(2500);
        }
    }

    @Test
    void junkFileIsRefusedWithAMessage() {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        assertThatThrownBy(() -> service.preview(new ByteArrayInputStream("not excel".getBytes())))
                .hasMessageContaining("could not be read");
    }

    @Test
    void editedRowIsRecheckedAndKeepsItsValues() {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));
        java.util.Map<String, String> f = new java.util.HashMap<>();
        f.put("Delivery Name", "B"); f.put("Delivery Phone", "12345"); f.put("Delivery Address", "y"); f.put("Delivery Pincode", "400001");
        f.put("Weight (kg)", "2"); f.put("Declared Value (Rs)", "100");
        var bad = service.checkRow(7, f);
        assertThat(bad.ok()).isFalse();
        assertThat(bad.row()).isEqualTo(7);
        assertThat(bad.error()).contains("Delivery phone");
        assertThat(bad.fields()).containsEntry("Delivery Phone", "12345");
    }

    @Test
    void resultsSheetListsEveryRowAndNeutralisesFormulas() throws Exception {
        PortalBulkBookingService service = svc(mock(RateComparisonService.class), mock(PortalBookingService.class));

        byte[] xlsx = service.resultsSheet(List.of(
                new PortalBulkBookingService.ResultLine(2, "Ravi", true, "26110000001", "OC-1", "Booked"),
                new PortalBulkBookingService.ResultLine(3, "=HYPERLINK(\"x\")", false, null, null, "Pincode not serviceable")));

        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
            assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Booked");
            assertThat(sheet.getRow(1).getCell(3).getStringCellValue()).isEqualTo("26110000001");
            assertThat(sheet.getRow(2).getCell(2).getStringCellValue()).isEqualTo("Not booked");
            assertThat(sheet.getRow(2).getCell(1).getStringCellValue()).startsWith(" =");
            assertThat(sheet.getRow(2).getCell(5).getStringCellValue()).isEqualTo("Pincode not serviceable");
        }
        assertThatThrownBy(() -> service.resultsSheet(List.of())).isInstanceOf(com.courier.shared.exception.BusinessRuleException.class);
    }
}
