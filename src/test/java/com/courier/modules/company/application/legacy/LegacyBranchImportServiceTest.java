package com.courier.modules.company.application.legacy;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.command.CreateBranchCommand;
import com.courier.modules.company.application.legacy.LegacyBranchImportService.Action;
import com.courier.modules.company.application.legacy.LegacyBranchImportService.Report;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.application.PincodeService;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegacyBranchImportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final BranchService branchService = mock(BranchService.class);
    private final BranchRepository repo = mock(BranchRepository.class);
    private final PincodeService pincodes = mock(PincodeService.class);
    private final com.courier.modules.company.domain.CompanyUserRepository users =
            mock(com.courier.modules.company.domain.CompanyUserRepository.class);
    private final java.util.Map<UUID, com.courier.modules.company.domain.User> created = new java.util.HashMap<>();
    private final List<Branch> ours = new ArrayList<>();
    private LegacyBranchImportService service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(repo.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(COMPANY, BranchStatus.ACTIVE)).thenReturn(ours);
        when(pincodes.geography(anyString())).thenReturn(Optional.empty());
        when(pincodes.geography("411045")).thenReturn(Optional.of(new PincodeGeography("Baner", "Baner", "Pune", "Pune", "Maharashtra")));
        when(pincodes.geography("411038")).thenReturn(Optional.of(new PincodeGeography("Kothrud", "Kothrud", "Pune", "Pune", "Maharashtra")));
        when(branchService.create(any())).thenAnswer(i -> {
            UUID id = UUID.randomUUID();
            created.put(id, new com.courier.modules.company.domain.User());
            return new BranchService.BranchCreation(
                    Branch.builder().branchCode(i.<CreateBranchCommand>getArgument(0).branchCode()).build(),
                    id, "bc0002@occpl.local", null, true, null, null);
        });
        when(users.findById(any())).thenAnswer(i -> Optional.ofNullable(created.get(i.<UUID>getArgument(0))));
        service = new LegacyBranchImportService(branchService, repo, pincodes, mock(AuditService.class), users);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static InputStream sheet(Object[]... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var s = wb.createSheet("Sheet1");
            String[] h = {"Sr.", "Branch Name", "Branch Code", "Email", "Contact No", "Address", "City", "State", "Pincode", "GST Number", "Contact Person"};
            Row hr = s.createRow(0);
            for (int i = 0; i < h.length; i++) hr.createCell(i).setCellValue(h[i]);
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 1);
                for (int i = 0; i < rows[r].length; i++) {
                    if (rows[r][i] instanceof Number n) row.createCell(i).setCellValue(n.doubleValue());
                    else if (rows[r][i] != null) row.createCell(i).setCellValue(String.valueOf(rows[r][i]));
                }
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private static Object[] old(String name, String code, String city, Object pin, String gst) {
        return new Object[]{1, name, code, "branch@occpl.in", 8446719393L, "Shop 1, Baner", city, "MAHARASHTRA", pin, gst, "Pradnya"};
    }

    private Branch ours(String code, String name) {
        Branch b = Branch.builder().branchCode(code).branchName(name).build();
        ours.add(b);
        when(repo.findByIdWithinCompany(eq(b.getId()), eq(COMPANY))).thenReturn(Optional.of(b));
        return b;
    }

    @Test
    @DisplayName("new branch: old code, city / district / state from the pincode master (not the sheet's MUMBAI), PAN from GST")
    void createsWithPincodeGeography() throws Exception {
        Report r = service.apply(sheet(old("BANER BR", "BC0002", "MUMBAI", 411045, "27AABCO9027D1ZK")), null);

        ArgumentCaptor<CreateBranchCommand> cmd = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(cmd.capture());
        assertThat(cmd.getValue().branchCode()).isEqualTo("BC0002");
        assertThat(cmd.getValue().city()).isEqualTo("Pune");
        assertThat(cmd.getValue().district()).isEqualTo("Pune");
        assertThat(cmd.getValue().panNumber()).isEqualTo("AABCO9027D");
        assertThat(cmd.getValue().remarks()).contains("Pradnya");
        // The last column is the branch's user: the login is made in that name, with the branch's number.
        assertThat(cmd.getValue().branchUser().firstName()).isEqualTo("Pradnya");
        assertThat(cmd.getValue().branchUser().lastName()).isEqualTo("-");
        assertThat(cmd.getValue().branchUser().mobile()).isEqualTo("8446719393");
        assertThat(cmd.getValue().branchUser().email()).isEqualTo("branch@occpl.in");   // the sheet's Email is the login
        assertThat(r.lines().get(0).warnings()).anyMatch(w -> w.contains("MUMBAI → Pune"));
        assertThat(r.lines().get(0).login()).isEqualTo("bc0002@occpl.local");
    }

    @Test
    @DisplayName("new branch login: the default password, to be changed at first sign-in; also without a Contact Person")
    void newLoginGetsDefaultPassword() throws Exception {
        Object[] noContact = old("BANER BR", "BC0002", "PUNE", 411045, "27AABCO9027D1ZK");
        noContact[noContact.length - 1] = null;
        Report r = service.apply(sheet(noContact), null);

        ArgumentCaptor<CreateBranchCommand> cmd = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(cmd.capture());
        assertThat(cmd.getValue().branchUser().password()).isEqualTo(LegacyBranchImportService.DEFAULT_PASSWORD);
        assertThat(created.values()).singleElement()
                .satisfies(u -> assertThat(u.isMustChangePassword()).isTrue());
        assertThat(r.defaultPassword()).isEqualTo(LegacyBranchImportService.DEFAULT_PASSWORD);
        assertThat(service.preview(sheet(noContact), null).defaultPassword()).isEqualTo(LegacyBranchImportService.DEFAULT_PASSWORD);
    }

    @Test
    @DisplayName("template: the columns this import reads, blank first sheet, example and notes (default password) on the second")
    void template() throws Exception {
        byte[] xlsx = service.template();

        // The first sheet is accepted as it is (headers recognised), just with no branches yet.
        assertThatThrownBy(() -> LegacyBranchImportService.read(new ByteArrayInputStream(xlsx)))
                .hasMessage("The sheet has no branches.");
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetAt(0).getSheetName()).isEqualTo("Branches");
            Row h = wb.getSheetAt(0).getRow(0);
            assertThat(java.util.stream.IntStream.range(0, h.getLastCellNum()).mapToObj(i -> h.getCell(i).getStringCellValue()))
                    .containsExactly(LegacyBranchImportService.COLUMNS.toArray(String[]::new));
            String notes = java.util.stream.StreamSupport
                    .stream(wb.getSheetAt(1).spliterator(), false)
                    .flatMap(r -> java.util.stream.StreamSupport.stream(r.spliterator(), false))
                    .map(c -> c.getStringCellValue()).reduce("", (a, b) -> a + "|" + b);
            assertThat(notes).contains("BC0003").contains(LegacyBranchImportService.DEFAULT_PASSWORD).contains("Branch Manager");
        }
    }

    @Test
    @DisplayName("new branch login: the sheet's Email is the login, its Contact No the mobile to sign in with")
    void loginFromSheetEmailAndMobile() throws Exception {
        Report preview = service.preview(sheet(old("BANER BR", "BC0002", "PUNE", 411045, "27AABCO9027D1ZK")), null);
        assertThat(preview.lines().get(0).message()).contains("branch@occpl.in").contains("8446719393");

        service.apply(sheet(old("BANER BR", "BC0002", "PUNE", 411045, "27AABCO9027D1ZK")), null);

        ArgumentCaptor<CreateBranchCommand> cmd = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(cmd.capture());
        assertThat(cmd.getValue().branchUser().email()).isEqualTo("branch@occpl.in");
        assertThat(cmd.getValue().branchUser().mobile()).isEqualTo("8446719393");
    }

    @Test
    @DisplayName("new branch login: an Email that is already a login, or repeats in the sheet, falls back to the made-up address")
    void loginEmailTakenFallsBack() throws Exception {
        when(users.findByEmail("taken@occpl.in")).thenReturn(Optional.of(new com.courier.modules.company.domain.User()));
        Object[] taken = old("BANER BR", "BC0002", "PUNE", 411045, "27AABCO9027D1ZK");
        taken[3] = "Taken@occpl.in";
        Object[] first = old("KOTHRUD BR", "BC0003", "PUNE", 411038, "27AABCO9027D1ZK");
        Object[] again = old("HADAPSAR BR", "BC0007", "PUNE", 411038, "27AABCO9027D1ZK");

        Report r = service.apply(sheet(taken, first, again), null);

        ArgumentCaptor<CreateBranchCommand> cmd = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService, org.mockito.Mockito.times(3)).create(cmd.capture());
        assertThat(cmd.getAllValues()).extracting(c -> c.branchUser().email())
                .containsExactly(null, "branch@occpl.in", null);
        assertThat(r.lines().get(0).warnings()).anyMatch(w -> w.contains("taken@occpl.in") && w.contains("already"));
        assertThat(r.lines().get(2).warnings()).anyMatch(w -> w.contains("branch@occpl.in") && w.contains("row 3"));
    }

    @Test
    @DisplayName("matched by name: takes the old code, keeps its name, fills only empty fields")
    void matchedByName() throws Exception {
        Branch kothrud = ours("KOTHRUD", "Kothrud Branch");
        kothrud.setEmail("keep@occpl.in");

        Report r = service.apply(sheet(old("KOTHRUD BR", "BC0003", "PUNE", 411038, "27AABCO9027D1ZK")), null);

        assertThat(r.lines().get(0).action()).isEqualTo(Action.UPDATE);
        assertThat(kothrud.getBranchCode()).isEqualTo("BC0003");
        assertThat(kothrud.getBranchName()).isEqualTo("Kothrud Branch");
        assertThat(kothrud.getEmail()).isEqualTo("keep@occpl.in");
        assertThat(kothrud.getPostalCode()).isEqualTo("411038");
        verify(branchService, never()).create(any());
    }

    @Test
    @DisplayName("the admin's pick wins (a branch here, or NEW); a code owned by another branch is an error")
    void picksAndCodeClash() throws Exception {
        Branch shaniwar = ours("SHANIWAR", "Shaniwar Peth");
        ours("BC0002", "Somewhere else");

        Report r = service.preview(sheet(old("HO PUNE", "BC0001", "PUNE", 411030, null), old("BANER BR", "BC0002", "PUNE", 411045, null)),
                Map.of("BC0001", shaniwar.getId().toString(), "BC0002", "NEW"));

        assertThat(r.lines().get(0).action()).isEqualTo(Action.UPDATE);
        assertThat(r.lines().get(0).branchName()).isEqualTo("Shaniwar Peth");
        assertThat(r.lines().get(1).action()).isEqualTo(Action.ERROR);
        assertThat(r.lines().get(1).message()).contains("already belongs to branch Somewhere else");
        assertThat(r.lines().get(0).warnings()).anyMatch(w -> w.contains("No GST"));
    }

    @Test
    @DisplayName("running it again is unchanged")
    void againUnchanged() throws Exception {
        Branch b = ours("BC0002", "BANER BR");
        b.setEmail("branch@occpl.in"); b.setMobile("8446719393"); b.setAddressLine1("Shop 1, Baner"); b.setCity("Pune");
        b.setDistrict("Pune"); b.setState("Maharashtra"); b.setPostalCode("411045"); b.setGstNumber("27AABCO9027D1ZK");
        b.setRemarks("x");
        Report r = service.preview(sheet(old("BANER BR", "BC0002", "MUMBAI", 411045, "27AABCO9027D1ZK")), null);
        assertThat(r.lines().get(0).action()).isEqualTo(Action.UNCHANGED);
    }

    @Test
    @DisplayName("a two-word branch user name is split into first and last name")
    void userName() throws Exception {
        Object[] row = old("HO PUNE", "BC0001", "PUNE", 411030, "27AABCO9027D1ZK");
        row[10] = "Gitesh  Wani";
        service.apply(sheet(row), null);
        ArgumentCaptor<CreateBranchCommand> cmd = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(cmd.capture());
        assertThat(cmd.getValue().branchUser().firstName()).isEqualTo("Gitesh");
        assertThat(cmd.getValue().branchUser().lastName()).isEqualTo("Wani");
    }

    @Test
    void nameKey() {
        assertThat(LegacyBranchImportService.nameKey("KOTHRUD BR")).isEqualTo(LegacyBranchImportService.nameKey("Kothrud Branch"));
        assertThat(LegacyBranchImportService.nameKey("SHIVAJI NAGAR BR")).isEqualTo("shivajinagar");
    }
}
