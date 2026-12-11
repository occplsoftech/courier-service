package com.courier.modules.vendorbilling.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.application.CoLoaderService;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.application.BillingPartnerImportService.Action;
import com.courier.modules.vendorbilling.application.BillingPartnerImportService.Report;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingPartnerImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String[] HEADER = {"Partner Name", "ROLE", "Vendor Branch Code", "Co-loader Name", "Mobile",
            "Vendor GST Type", "Vendor GST Rate", "GSTIN", "Credit Days"};

    private final BillingPartnerService partnersService = mock(BillingPartnerService.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CoLoaderRepository coLoaders = mock(CoLoaderRepository.class);
    private final CoLoaderService coLoaderService = mock(CoLoaderService.class);
    private BillingPartnerImportService service;
    private final UUID puneBranch = UUID.randomUUID();
    private final UUID blueDart = UUID.randomUUID();
    private final UUID existingPartner = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new BillingPartnerImportService(partnersService, partners, branches, coLoaders, coLoaderService,
                mock(AuditService.class));
        Branch b = new Branch();
        b.setId(puneBranch);
        b.setBranchCode("PDP-PUNE");
        b.setBranchType(BranchType.PICKUP_DELIVERY_PARTNER);
        when(branches.findAllOfType(COMPANY, BranchType.PICKUP_DELIVERY_PARTNER)).thenReturn(List.of(b));
        CoLoader cl = new CoLoader();
        cl.setId(blueDart);
        cl.setName("Blue Dart");
        when(coLoaders.list(COMPANY, true)).thenReturn(List.of(cl));
        when(partners.findByNameKey(eq(COMPANY), anyString())).thenReturn(Optional.empty());
        BillingPartner existing = new BillingPartner();
        existing.setId(existingPartner);
        when(partners.findByNameKey(COMPANY, "bluedart")).thenReturn(Optional.of(existing));
        when(partnersService.conflicts(any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static InputStream sheet(Object[]... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet();
            Row h = s.createRow(0);
            for (int i = 0; i < HEADER.length; i++) h.createCell(i).setCellValue(HEADER[i]);
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 1);
                for (int i = 0; i < rows[r].length; i++) {
                    Object v = rows[r][i];
                    if (v instanceof Number n) row.createCell(i).setCellValue(n.doubleValue());
                    else if (v != null) row.createCell(i).setCellValue(v.toString());
                }
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private InputStream sample() throws Exception {
        return sheet(
                new Object[]{"Pune Express", "Vendor", "pdp-pune", null, "9876543210", "None", null, null, 15},
                new Object[]{"Blue Dart", "Co-loader", null, null, null, null, null, null, null},
                new Object[]{"Trackon", "both", "PDP-PUNE", "Trackon Couriers", "9876500000", "Forward", 18, "27ABCDE1234F1Z5", null},
                new Object[]{"Ghost", "Vendor", "NOPE", null, null, null, null, null, null},
                new Object[]{"pune  express", "Driver", null, null, "9876543210", null, null, null, 400});
    }

    @Test
    void previewSortsRowsWithoutSaving() throws Exception {
        Report r = service.preview(sample());
        assertThat(r.applied()).isFalse();
        assertThat(r.rows()).isEqualTo(5);
        assertThat(r.lines()).extracting(BillingPartnerImportService.Line::action)
                .containsExactly(Action.CREATE, Action.UPDATE, Action.CREATE, Action.ERROR, Action.ERROR);
        assertThat(r.lines().get(0).row()).isEqualTo(2);
        assertThat(r.lines().get(2).createsCoLoader()).isTrue();
        assertThat(r.lines().get(3).problems()).containsExactly("No Pickup-Delivery Partner branch has code NOPE.");
        assertThat(r.lines().get(4).problems()).contains(
                "Role must be Vendor, Co-loader or Both: Driver",
                "Credit days must be 0 to 365.",
                "Partner pune express appears on two rows.",
                "Mobile 9876543210 appears on two rows.");
        assertThat(r.create()).isEqualTo(2);
        assertThat(r.update()).isEqualTo(1);
        assertThat(r.errors()).isEqualTo(2);
        verify(partnersService, never()).create(any());
        verify(coLoaderService, never()).create(any(), any(), any(), any());
    }

    @Test
    void applySavesValidRowsAndCreatesMissingCoLoaders() throws Exception {
        UUID trackon = UUID.randomUUID();
        CoLoader made = new CoLoader();
        made.setId(trackon);
        when(coLoaderService.create(eq("Trackon Couriers"), isNull(), eq("9876500000"), isNull())).thenReturn(made);

        Report r = service.apply(sample());

        assertThat(r.applied()).isTrue();
        ArgumentCaptor<PartnerCommand> created = ArgumentCaptor.forClass(PartnerCommand.class);
        verify(partnersService, org.mockito.Mockito.times(2)).create(created.capture());
        assertThat(created.getAllValues().get(0).vendorBranchId()).isEqualTo(puneBranch);
        assertThat(created.getAllValues().get(0).creditDays()).isEqualTo(15);
        assertThat(created.getAllValues().get(1).coLoaderId()).isEqualTo(trackon);
        assertThat(created.getAllValues().get(1).vendorGstType()).isEqualTo(GstType.FORWARD);
        ArgumentCaptor<PartnerCommand> updated = ArgumentCaptor.forClass(PartnerCommand.class);
        verify(partnersService).update(eq(existingPartner), updated.capture());
        assertThat(updated.getValue().coLoaderId()).isEqualTo(blueDart);
    }

    @Test
    void refusesASheetWithoutTheRequiredColumns() throws Exception {
        InputStream noRole;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet().createRow(0).createCell(0).setCellValue("Name");
            wb.write(out);
            noRole = new ByteArrayInputStream(out.toByteArray());
        }
        assertThatThrownBy(() -> service.preview(noRole)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Role");
    }
}
