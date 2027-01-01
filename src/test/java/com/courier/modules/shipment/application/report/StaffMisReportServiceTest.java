package com.courier.modules.shipment.application.report;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.shipment.application.report.StaffMisReportService.Column;
import com.courier.modules.shipment.application.report.StaffMisReportService.ColumnFilter;
import com.courier.modules.shipment.application.report.StaffMisReportService.Filter;
import com.courier.modules.shipment.application.report.StaffMisReportService.Report;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

class StaffMisReportServiceTest {

    private final UUID companyId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final StaffMisReportService service = new StaffMisReportService(jdbc);
    private final LocalDate day = LocalDate.of(2026, 12, 1);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(companyId);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role) {
        AuthenticatedUser u = new AuthenticatedUser(userId, companyId, "staff@example.test", Set.of(role), "t");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    @Test
    void sheetsCarryTheSampleWorkbookHeaders() {
        assertThat(StaffMisReportService.MIS_COLUMNS).extracting(Column::header).containsExactly(
                "Booking Date", "Shipment No", "Customer", "Consigner", "Pincode", "Consignee", "Full Address", "Receiver City", "District",
                "Receiver Pincode",
                "State", "Mode", "Pay Mode", "Bill Generated", "Amount", "NOP", "Actual Weight",
                "Volumetric Weight", "Chargeable Weight", "Branch Name", "User", "Eway No",
                "Forwarding No", "Forwarder Name");
        assertThat(StaffMisReportService.ACCOUNT_COLUMNS).hasSize(52).extracting(Column::header).doesNotContain("Network")
                .startsWith("SrNo", "Booking Date").contains("State", "District", "Receiver Full Address");
        assertThat(StaffMisReportService.ACCOUNT_COLUMNS.get(51).header()).isEqualTo("Branch");
        assertThat(StaffMisReportService.SHIPMENT_COLUMNS).hasSize(37).extracting(Column::header)
                .startsWith("Booking Date").contains("Shipment No", "LxWxH", "State", "District", "Delivery Full Address").doesNotContain("Order ID", "Dimension")
                .endsWith("Updation Date");
        // The number of pieces, then the three weights, stand together in every sheet.
        for (List<StaffMisReportService.Column> sheet : List.of(StaffMisReportService.MIS_COLUMNS, StaffMisReportService.ACCOUNT_COLUMNS,
                StaffMisReportService.SHIPMENT_COLUMNS)) {
            assertThat(sheet).extracting(StaffMisReportService.Column::header)
                    .containsSequence(sheet == StaffMisReportService.SHIPMENT_COLUMNS ? "No of Parcels" : "NOP", "Actual Weight", "Volumetric Weight", "Chargeable Weight").doesNotContain("Weight");
        }
        // The forwarder's name stands right after its number in every report, worked out one way.
        for (Report r : Report.values()) {
            List<String> keys = StaffMisReportService.columns(r).stream().map(Column::key).toList();
            assertThat(keys.get(keys.indexOf("forwarderName") - 1)).as(r.name()).isIn("forwardingNo", "fwdNo", "forwardingNumber");
            assertThat(StaffMisReportService.cells(r).get("forwarderName")).isEqualTo(StaffMisReportService.cells(Report.MIS).get("forwarderName"));
        }
        // Every column but SrNo can be filtered on its heading, in all three sheets.
        for (Report r : Report.values()) {
            assertThat(StaffMisReportService.columns(r)).allSatisfy(col ->
                    assertThat(col.key().equals("srNo") || StaffMisReportService.cells(r).containsKey(col.key())).as(r + " " + col.key()).isTrue());
        }
    }

    @Test
    void newReportsAreHeadedAsTheOwnersFiles() {
        String[] booking = {"Sr.No.", "Booking Date", "Shipment No.", "Sender", "Sender Address", "Sender City", "Sender Pincode",
                "Sender Mobile", "Receiver", "Full Address", "Destination", "District", "Destination State", "Dest. Pincode",
                "Receiver Mobile", "Booking Branch", "User Name", "Delivery Branch", "Delivery Person", "Forwarder No.", "Forwarder Name", "Status",
                "Remark", "Delivered On", "EDD Date", "Pay Mode", "Topay Amt", "Cod Amt", "Dispatch Mode", "Type",
                "Product Discription", "Ref No", "Invoice Value", "Qty"};
        String[] account = {"Actual Wt. (kg)", "Chargeable Wt. (kg)", "Billing Wt. (Kg)", "L x B x H (cm)", "Freight",
                "Handling Charge", "Pickup Charge", "ODA Charge", "Delivery Charge", "Insurancee", "COD", "AWB Ch", "Other Ch",
                "Green Tax", "Appt Ch", "Reverse Pickup", "Labour Ch", "Value Cargo", "Special Vehicle", "Fov Charges", "Total",
                "Fuel Surcharge", "Sub Total", "CGST Tax", "SGST Tax", "IGST Tax", "Grand Total"};
        assertThat(StaffMisReportService.columns(Report.NEW_BOOKING)).extracting(Column::header)
                .containsExactly(java.util.stream.Stream.concat(java.util.Arrays.stream(booking), java.util.stream.Stream.of("Billing Wt"))
                        .toArray(String[]::new)).hasSize(35);
        assertThat(StaffMisReportService.columns(Report.NEW_ACCOUNT)).extracting(Column::header)
                .containsExactly(java.util.stream.Stream.concat(java.util.Arrays.stream(booking), java.util.Arrays.stream(account))
                        .toArray(String[]::new)).hasSize(61);
        // Every charge, and the city, is worked out as in the Account MIS.
        for (String key : List.of("destination", "freight", "handlingCharge", "otherCh", "total", "fuelSurcharge", "subTotal", "cgst",
                "sgst", "igst", "grandTotal")) {
            assertThat(StaffMisReportService.cells(Report.NEW_ACCOUNT).get(key)).as(key)
                    .isEqualTo(StaffMisReportService.cells(Report.ACCOUNT).get(key));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBranchOpensTheNewReportsForItsOwnShipments() {
        signIn(Roles.BRANCH_MANAGER);
        UUID branch = UUID.randomUUID();
        when(jdbc.query(contains("FROM users WHERE id"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(branch));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(0));
        for (Report r : List.of(Report.NEW_ACCOUNT, Report.NEW_BOOKING)) {
            service.page(r, new Filter(day, day, null, null, false), 0, 50);
        }
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).queryForObject(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sql.getAllValues()).allSatisfy(q -> assertThat(q).contains("s.booking_branch_id = :own"));
    }

    @Test
    void accountChargesHaveTheirOwnColumnsNotOtherCh() {
        var cells = StaffMisReportService.cells(Report.ACCOUNT);
        // The clerk's Charges Master lines come out of other_charges into their own columns.
        assertThat(cells.get("pickupCharge")).isEqualTo("bl.pickup");
        assertThat(cells.get("awbCh")).isEqualTo("bl.awb");
        assertThat(cells.get("greenTax")).isEqualTo("bl.green_tax");
        assertThat(cells.get("reversePickup")).isEqualTo("bl.reverse_pickup");
        assertThat(cells.get("handlingCharge")).contains("bl.handling");
        assertThat(cells.get("deliveryCharge")).contains("bl.delivery");
        assertThat(cells.get("apptCh")).contains("bl.appointment");
        assertThat(cells.get("otherCh")).startsWith("COALESCE(c.other_charges, 0) - (bl.handling")
                .contains("bl.fuel").contains("c.applicable_charges").contains("c.to_pay_charge");
        // FOV is the insurance charge when Insurance Applicable was ticked; the Insurance column then leaves it out.
        assertThat(cells.get("fovCharges")).isEqualTo("IF(s.insurance_applicable, COALESCE(c.insurance_charge, 0), 0)");
        assertThat(cells.get("insurance")).startsWith("IF(s.insurance_applicable, 0,");
        // The customer's own fuel line moves to Fuel Surcharge; Sub Total stays the same figure.
        assertThat(cells.get("fuelSurcharge")).isEqualTo("c.fuel_charge + bl.fuel");
        assertThat(cells.get("total")).endsWith(" - bl.fuel");
        assertThat(cells.get("subTotal")).doesNotContain("bl.");
        // Every query that reads report columns joins the lines.
        assertThat(StaffMisReportService.BOOKING_LINES).contains("LEFT JOIN LATERAL").contains("x.deleted = FALSE");
    }

    @Test
    void datesAreRequiredAndInOrder() {
        signIn(Roles.COMPANY_ADMIN);
        assertThatThrownBy(() -> service.page(Report.MIS, new Filter(null, day, null, null, false), 0, 50))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.page(Report.MIS, new Filter(day, day.minusDays(1), null, null, false), 0, 50))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.page(Report.MIS, new Filter(day, day.plusDays(400), null, null, false), 0, 50))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void companyAdminSeesTheWholeCompanyWithoutCancelled() {
        signIn(Roles.COMPANY_ADMIN);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(3));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());

        var t = service.page(Report.ACCOUNT, new Filter(day, day, null, null, false), 0, 50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(t.totalElements()).isEqualTo(3);
        assertThat(t.summary().amount()).isEqualByComparingTo("500");
        assertThat(sql.getValue()).contains("s.status <> 'CANCELLED'").doesNotContain(":own");
        assertThat(t.columns()).hasSize(52);
        verify(jdbc, never()).query(contains("FROM users WHERE id"), any(SqlParameterSource.class), any(RowMapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void branchUserIsLimitedToTheirBranch() {
        signIn(Roles.BRANCH_MANAGER);
        UUID branch = UUID.randomUUID();
        when(jdbc.query(contains("FROM users WHERE id"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(branch));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(0));

        service.page(Report.MIS, new Filter(day, day, null, null, true), 0, 50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).queryForObject(sql.capture(), params.capture(), any(RowMapper.class));
        assertThat(sql.getValue()).contains("s.booking_branch_id = :own").doesNotContain("CANCELLED");
        assertThat((byte[]) ((MapSqlParameterSource) params.getValue()).getValue("own"))
                .isEqualTo(StaffMisReportService.bytes(branch));
    }

    @Test
    @SuppressWarnings("unchecked")
    void financeSeesTheWholeCompany() {
        signIn(com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(0));

        service.page(Report.MIS, new Filter(day, day, null, null, false), 0, 50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sql.getValue()).doesNotContain(":own");
        verify(jdbc, never()).query(contains("FROM users WHERE id"), any(SqlParameterSource.class), any(RowMapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void headingFiltersNarrowTheTotalsAndTheRows() {
        signIn(Roles.COMPANY_ADMIN);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(1));
        Map<String, ColumnFilter> columns = new LinkedHashMap<>();
        columns.put("pickupCity", new ColumnFilter(null, false, List.of("Pune", "")));
        columns.put("branch", new ColumnFilter("50%_!", true, List.of("Baner")));
        columns.put("status", new ColumnFilter("drs", true, List.of()));
        columns.put("updationDate", new ColumnFilter("06-12", true, List.of()));

        service.page(Report.SHIPMENT, new Filter(day, day, null, null, false, columns), 0, 50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).queryForObject(sql.capture(), params.capture(), any(RowMapper.class));
        verify(jdbc).query(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sql.getAllValues()).hasSize(2).allSatisfy(q -> assertThat(q)
                .contains("LEFT JOIN branches b", "AND COALESCE(s.from_city, '') IN (:col0)",
                        "AND COALESCE(b.branch_name, '') LIKE :col1Like ESCAPE '!' AND COALESCE(b.branch_name, '') NOT IN (:col1)",
                        "AND s.status IN (:col2Like)",
                        "AND COALESCE(DATE_FORMAT(s.updated_at + INTERVAL 330 MINUTE, '%d-%m-%Y'), '') LIKE :col3Like"));
        assertThat(params.getValue().getValue("col0")).isEqualTo(List.of("Pune", ""));
        assertThat(params.getValue().getValue("col1Like")).isEqualTo("%50!%!_!!%");
        assertThat(params.getValue().getValue("col2Like")).isEqualTo(List.of("OUT_FOR_DELIVERY"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aHeadingListsItsValuesWithinTheOtherFilters() {
        signIn(Roles.COMPANY_ADMIN);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(
                java.util.Collections.nCopies(StaffMisReportService.MAX_VALUES + 1, new StaffMisReportService.ColumnValue("x", 1)));
        Map<String, ColumnFilter> columns = Map.of("branch", new ColumnFilter(null, false, List.of("Baner")),
                "pickupCity", new ColumnFilter(null, false, List.of("Pune")));

        var v = service.values(Report.SHIPMENT, new Filter(day, day, null, null, false, columns), "pickupCity", "mum");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sql.getValue()).contains("COALESCE(b.branch_name, '') IN (", "COALESCE(s.from_city, '') LIKE ")
                .doesNotContain("COALESCE(s.from_city, '') IN (");
        assertThat(v.more()).isTrue();
        assertThat(v.values()).hasSize(StaffMisReportService.MAX_VALUES);
    }

    @Test
    void onlyKnownColumnsCanBeFiltered() {
        signIn(Roles.COMPANY_ADMIN);
        Map<String, ColumnFilter> bad = Map.of("1=1) OR (1", new ColumnFilter(null, false, List.of("x")));
        for (Report r : Report.values()) {
            assertThatThrownBy(() -> service.page(r, new Filter(day, day, null, null, false, bad), 0, 50))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no column");
        }
        assertThatThrownBy(() -> service.values(Report.ACCOUNT, new Filter(day, day, null, null, false), "srNo", null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no column");
    }

    @Test
    @SuppressWarnings("unchecked")
    void misAndAccountHeadingsFilterToo() {
        signIn(Roles.COMPANY_ADMIN);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(summary(1));
        service.page(Report.MIS, new Filter(day, day, null, null, false, Map.of(
                "state", new ColumnFilter(null, false, List.of("MAHARASHTRA")),
                "bookingDate", new ColumnFilter(null, false, List.of("2026-12-01")))), 0, 50);
        service.page(Report.ACCOUNT, new Filter(day, day, null, null, false, Map.of(
                "billType", new ColumnFilter(null, false, List.of("Credit")))), 0, 50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).query(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sql.getAllValues().get(0)).startsWith("SELECT s.booking_date AS `bookingDate`")
                .contains("pincode_master_sheet ps WHERE ps.pincode = s.delivery_pincode", "COALESCE(DATE_FORMAT(s.booking_date, '%Y-%m-%d'), '') IN (")
                .endsWith("ORDER BY s.booking_date, s.shipment_number LIMIT :limit OFFSET :offset");
        assertThat(sql.getAllValues().get(1)).startsWith("SELECT s.booking_date AS `date`")
                .contains("COALESCE(CASE WHEN pm.code = 'TBB'", "AS `cgst`", "AS `igst`").doesNotContain("AS `srNo`");
    }

    @Test
    void unbilledIsTheAccountMisOfShipmentsOnNoInvoice() {
        signIn(Roles.COMPANY_ADMIN);
        assertThat(StaffMisReportService.columns(Report.UNBILLED)).isEqualTo(StaffMisReportService.ACCOUNT_COLUMNS);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        service.billable(new Filter(day, day, null, null, true)); // asking for cancelled ones changes nothing
        verify(jdbc).query(sql.capture(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.<RowMapper<Object>>any());
        assertThat(sql.getValue()).contains("NOT EXISTS (SELECT 1 FROM customer_invoice_lines l", "s.business_customer_id IS NOT NULL",
                "s.status <> 'CANCELLED'", "NOT (s.rate_pending OR (s.legacy_order_id IS NOT NULL AND COALESCE(c.net_amount, 0) = 0))")
                .doesNotContain("AND s.legacy_order_id IS NULL");
    }

    @Test
    void onlyTheCompanyAdminOpensUnbilled() {
        signIn(DefaultRoleCatalog.FINANCE_USER);
        assertThatThrownBy(() -> service.page(Report.UNBILLED, new Filter(day, day, null, null, false), 0, 50))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void exportRefusesTooManyRows() {
        signIn(Roles.COMPANY_ADMIN);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn((long) StaffMisReportService.MAX_EXPORT + 1);
        assertThatThrownBy(() -> service.export(Report.MIS, new Filter(day, day, null, null, false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Export at most");
    }

    @Test
    void workbookHasHeadersAndTypedCells() throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("awbNo", "BC0001-000001");
        row.put("bookingDate", "2026-12-04");
        row.put("amount", new java.math.BigDecimal("185.00"));
        byte[] x = StaffMisReportService.workbook("MIS", StaffMisReportService.MIS_COLUMNS, List.of(row));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(x))) {
            Sheet s = wb.getSheet("MIS");
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Booking Date");
            assertThat(s.getRow(0).getCell(1).getStringCellValue()).isEqualTo("Shipment No");
            assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("04-12-2026");
            assertThat(s.getRow(1).getCell(1).getStringCellValue()).isEqualTo("BC0001-000001");
            assertThat(s.getRow(1).getCell(14).getNumericCellValue()).isEqualTo(185.0);   // Amount: after Full Address and District
        }
    }

    private static StaffMisReportService.Summary summary(long n) {
        return new StaffMisReportService.Summary(n, java.math.BigDecimal.ONE, new java.math.BigDecimal("500"), java.math.BigDecimal.TEN);
    }

    @Test
    void aCityIsSpelledOneWayInEverySheet() throws Exception {
        for (String saved : List.of("PUNE CITY", "pune city", "Pune City")) {
            var rs = mock(java.sql.ResultSet.class);
            when(rs.getString(anyString())).thenReturn(saved);
            for (Report r : Report.values()) {
                Map<String, Object> row = StaffMisReportService.row(rs, StaffMisReportService.columns(r), 1);
                assertThat(row.entrySet()).filteredOn(e -> StaffMisReportService.CITIES.contains(e.getKey())).isNotEmpty()
                        .allSatisfy(e -> assertThat(e.getValue()).isEqualTo("Pune City"));
                assertThat(row.getOrDefault("consignee", row.getOrDefault("consigneeName", row.get("receiver")))).isEqualTo(saved); // names stay as typed
            }
        }
    }

    @Test
    void statusReadsAsWords() {
        assertThat(StaffMisReportService.label("IN_SCAN")).isEqualTo("In Scan");
        assertThat(StaffMisReportService.label("OUT_FOR_DELIVERY")).isEqualTo("DRS");
        assertThat(StaffMisReportService.label(null)).isNull();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a credit row's charge amounts are blank for a branch user; COD and the goods value stay")
    void creditRowBlankForBranchUser() throws Exception {
        var rs = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(rs.getBoolean("__credit")).thenReturn(true);
        org.mockito.Mockito.when(rs.getBigDecimal(org.mockito.ArgumentMatchers.anyString())).thenReturn(new java.math.BigDecimal("590"));
        org.mockito.Mockito.when(rs.getString("awbNo")).thenReturn("OC1");
        var cols = java.util.List.of(new StaffMisReportService.Column("awbNo", "Shipment No", "text"),
                new StaffMisReportService.Column("amount", "Amount", "money"),
                new StaffMisReportService.Column("freight", "Freight", "money"),
                new StaffMisReportService.Column("cod", "COD", "money"),
                new StaffMisReportService.Column("invoiceValue", "Invoice Value", "money"));

        var hidden = StaffMisReportService.row(rs, cols, 1, true);
        assertThat(hidden.get("awbNo")).isEqualTo("OC1");
        assertThat(hidden.get("amount")).isNull();
        assertThat(hidden.get("freight")).isNull();
        assertThat(hidden.get("cod")).isNotNull();
        assertThat(hidden.get("invoiceValue")).isNotNull();
        assertThat(StaffMisReportService.row(rs, cols, 1, false).get("amount")).isNotNull();   // the company admin
        assertThat(StaffMisReportService.cells(StaffMisReportService.Report.MIS)).isNotEmpty();
    }
}
