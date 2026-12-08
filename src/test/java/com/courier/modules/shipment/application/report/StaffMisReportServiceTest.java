package com.courier.modules.shipment.application.report;

import com.courier.modules.shipment.application.report.StaffMisReportService.Column;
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
                "AWB.No", "Customer", "Consigner", "Pincode", "Consignee", "Receiver City", "Receiver Pincode", "Booking date",
                "Mode", "Pay Mode", "Bill Generated", "Amount", "Weight", "NOP", "Branch Name", "User", "Eway No",
                "Forwarding No", "Forwarder Name");
        assertThat(StaffMisReportService.ACCOUNT_COLUMNS).hasSize(47);
        assertThat(StaffMisReportService.ACCOUNT_COLUMNS.get(0).header()).isEqualTo("SrNo");
        assertThat(StaffMisReportService.ACCOUNT_COLUMNS.get(46).header()).isEqualTo("Branch");
        assertThat(StaffMisReportService.SHIPMENT_COLUMNS).hasSize(32);
        assertThat(StaffMisReportService.SHIPMENT_COLUMNS.get(31).header()).isEqualTo("Updation Date");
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
        assertThat(t.columns()).hasSize(47);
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
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("AWB.No");
            assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("BC0001-000001");
            assertThat(s.getRow(1).getCell(7).getStringCellValue()).isEqualTo("04-12-2026");
            assertThat(s.getRow(1).getCell(11).getNumericCellValue()).isEqualTo(185.0);
        }
    }

    private static StaffMisReportService.Summary summary(long n) {
        return new StaffMisReportService.Summary(n, java.math.BigDecimal.ONE, new java.math.BigDecimal("500"), java.math.BigDecimal.TEN);
    }

    @Test
    void statusReadsAsWords() {
        assertThat(StaffMisReportService.label("IN_SCAN")).isEqualTo("In Scan");
        assertThat(StaffMisReportService.label("OUT_FOR_DELIVERY")).isEqualTo("DRS");
        assertThat(StaffMisReportService.label(null)).isNull();
    }
}
