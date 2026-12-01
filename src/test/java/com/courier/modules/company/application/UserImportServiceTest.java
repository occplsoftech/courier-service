package com.courier.modules.company.application;

import com.courier.modules.company.application.UserImportService.Action;
import com.courier.modules.company.application.UserImportService.Report;
import com.courier.modules.company.application.command.CreateUserCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.company.domain.CompanyRole;
import com.courier.modules.company.domain.CompanyRoleRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserImportServiceTest {

    final UUID company = UUID.randomUUID();
    final BranchRepository branches = mock(BranchRepository.class);
    final CompanyRoleRepository roles = mock(CompanyRoleRepository.class);
    final CompanyUserRepository users = mock(CompanyUserRepository.class);
    final UserService userService = mock(UserService.class);
    final TransactionTemplate tx = mock(TransactionTemplate.class);
    final UserImportService service = new UserImportService(branches, roles, users, userService, tx);
    Branch ho;
    Branch hadapsar;
    final List<CompanyRole> roleRows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        ho = branch("BC0001", "HO PUNE");
        hadapsar = branch("BC0007", "HADAPSAR BR");
        when(branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(company, BranchStatus.ACTIVE)).thenReturn(List.of(ho, hadapsar));
        for (String code : List.of("DELIVERY_PERSON", "DELIVERY_OPERATOR", "BOOKING_OPERATOR", "BRANCH_MANAGER")) {
            CompanyRole r = new CompanyRole();
            r.setId(UUID.randomUUID());
            r.setRoleCode(code);
            r.setCompanyId(company);
            roleRows.add(r);
        }
        when(roles.findAllByOrderByRoleCodeAsc()).thenReturn(roleRows);
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        when(users.isEmailTaken(any(), anyString(), any())).thenReturn(false);
        when(userService.create(any())).thenAnswer(i -> {
            User u = new User();
            u.setId(UUID.randomUUID());
            return new UserService.CreatedUser(u, false, List.of());
        });
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private Branch branch(String code, String name) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setBranchCode(code);
        b.setBranchName(name);
        return b;
    }

    private UUID role(String code) {
        return roleRows.stream().filter(r -> r.getRoleCode().equals(code)).findFirst().orElseThrow().getId();
    }

    static InputStream sheet(String[]... rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet();
            String[] h = {"Username", "Name", "Email", "Contact No", "UserType", "Branch Code"};
            Row hr = s.createRow(0);
            for (int i = 0; i < h.length; i++) hr.createCell(i).setCellValue(h[i]);
            int n = 1;
            for (String[] r : rows) {
                Row x = s.createRow(n++);
                for (int i = 0; i < r.length; i++) if (r[i] != null) x.createCell(i).setCellValue(r[i]);
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    @Test
    void mappings() {
        assertThat(UserImportService.username("MANAS BHALERAO")).isEqualTo("manas.bhalerao");
        assertThat(UserImportService.username("Manas Bhalerao_SHANIVAR PETH")).isEqualTo("manas.bhalerao_shanivar.peth");
        assertThat(UserImportService.username("DIRECT VEHICLE - SPECIAL")).isEqualTo("direct.vehicle-special");
        assertThat(UserImportService.username("LU0001")).isEqualTo("lu0001");
        assertThat(UserImportService.username("A")).isNull();
        assertThat(UserImportService.roleCode("Delivery Boy")).isEqualTo("DELIVERY_PERSON");
        assertThat(UserImportService.roleCode("Delivery Person")).isEqualTo("DELIVERY_PERSON");
        assertThat(UserImportService.roleCode("Rider")).isEqualTo("DELIVERY_PERSON");
        assertThat(UserImportService.roleCode("Delivery")).isEqualTo("DELIVERY_OPERATOR");
        assertThat(UserImportService.roleCode("Staff")).isEqualTo("BOOKING_OPERATOR");
        assertThat(UserImportService.roleCode("Admin")).isEqualTo("BRANCH_MANAGER");
        assertThat(UserImportService.mobile("9999999999")).isNull();
        assertThat(UserImportService.mobile("8237011137")).isEqualTo("8237011137");
        assertThat(UserImportService.branch("BC0007--HADAPSAR BR", List.of(ho, hadapsar))).isSameAs(hadapsar);
        assertThat(UserImportService.branch("XX99--HO PUNE", List.of(ho, hadapsar))).isSameAs(ho);
        assertThat(UserImportService.splitName("CHANDRAKANT BORSE")).containsExactly("CHANDRAKANT", "BORSE");
    }

    @Test
    void previewSavesNothingAndExplainsEachRow() throws Exception {
        Report r = service.preview(sheet(
                new String[]{"LU0001", "Ravi Inamdar", "ravi@occpl.test", "8237011137", "Delivery Boy", "BC0001--HO PUNE"},
                new String[]{"pune delivery", "Pune Delivery", "ops.occpl@gmail.com", "9999999999", "Delivery Boy", "BC0001--HO PUNE"},
                new String[]{"ROHIT YADAV", "Rohit Yadav", "ops.occpl@gmail.com", null, "Staff", "BC0007--HADAPSAR BR"},
                new String[]{"KOTHRUD", "Kothrud", null, null, "Admin", "BC0003--KOTHRUD BR"},
                new String[]{"SOMEONE", "Someone", null, null, "Driver", "BC0001--HO PUNE"}));
        assertThat(r.applied()).isFalse();
        assertThat(r.defaultPassword()).isEqualTo("Pass@12345");
        assertThat(r.create()).isEqualTo(3);
        assertThat(r.errors()).isEqualTo(2);
        assertThat(r.lines().get(0).email()).isEqualTo("ravi@occpl.test");
        assertThat(r.lines().get(1).email()).isEqualTo("pune.delivery@no-email.invalid");
        assertThat(r.lines().get(1).emailNote()).contains("shared");
        assertThat(r.lines().get(1).mobile()).isNull();
        assertThat(r.lines().get(2).username()).isEqualTo("rohit.yadav");
        assertThat(r.lines().get(2).branch()).isEqualTo("BC0007 HADAPSAR BR");
        assertThat(r.lines().get(3).message()).contains("No active branch");
        assertThat(r.lines().get(4).message()).contains("not Delivery Boy, Staff or Admin");
        verify(userService, never()).create(any());
    }

    @Test
    void importCreatesEachUserAtTheirBranchWithTheRoleAndDefaultPassword() throws Exception {
        Report r = service.apply(sheet(
                new String[]{"LU0001", "Ravi Inamdar", "ravi@occpl.test", "8237011137", "Delivery Boy", "BC0001--HO PUNE"},
                new String[]{"MITESH", "MITESH SHAH", null, null, "Admin", "BC0007--HADAPSAR BR"}));
        assertThat(r.applied()).isTrue();
        assertThat(r.create()).isEqualTo(2);
        ArgumentCaptor<CreateUserCommand> c = ArgumentCaptor.forClass(CreateUserCommand.class);
        verify(userService, times(2)).create(c.capture());
        CreateUserCommand first = c.getAllValues().get(0);
        assertThat(first.username()).isEqualTo("lu0001");
        assertThat(first.firstName()).isEqualTo("Ravi");
        assertThat(first.lastName()).isEqualTo("Inamdar");
        assertThat(first.password()).isEqualTo("Pass@12345");
        assertThat(first.branchId()).isEqualTo(ho.getId());
        assertThat(first.roleIds()).containsExactly(role("DELIVERY_PERSON"));
        CreateUserCommand admin = c.getAllValues().get(1);
        assertThat(admin.branchId()).isEqualTo(hadapsar.getId());
        assertThat(admin.roleIds()).containsExactly(role("BRANCH_MANAGER"));
        assertThat(admin.email()).isEqualTo("mitesh@no-email.invalid");
        verify(tx, times(2)).executeWithoutResult(any());   // each user flagged: new password at first sign-in
    }

    @Test
    void reuploadSkipsExistingUsersAndOneFailureDoesNotStopTheRest() throws Exception {
        User existing = new User();
        existing.setCompanyId(company);
        existing.setEmail("ravi@occpl.test");
        when(users.findByUsername("lu0001")).thenReturn(Optional.of(existing));
        when(userService.create(any())).thenThrow(new BusinessRuleException("Email is taken")).thenAnswer(i -> {
            User u = new User();
            u.setId(UUID.randomUUID());
            return new UserService.CreatedUser(u, false, List.of());
        });
        Report r = service.apply(sheet(
                new String[]{"LU0001", "Ravi Inamdar", "ravi@occpl.test", null, "Delivery Boy", "BC0001--HO PUNE"},
                new String[]{"SANDHYA", "Sandhya", null, null, "Staff", "BC0001--HO PUNE"},
                new String[]{"SANGITA", "Sangita", null, null, "Staff", "BC0001--HO PUNE"}));
        assertThat(r.exists()).isEqualTo(1);
        assertThat(r.errors()).isEqualTo(1);
        assertThat(r.create()).isEqualTo(1);
        assertThat(r.lines().get(1).message()).isEqualTo("Email is taken");
    }

    @Test
    void refusesAnotherSheet() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet().createRow(0).createCell(0).setCellValue("AWB");
            wb.write(out);
            assertThatThrownBy(() -> service.preview(new ByteArrayInputStream(out.toByteArray())))
                    .hasMessageContaining("not a user list");
        }
    }

    /** -Duser.file=... prints what the real list would do (not part of the build). */
    @Test
    void realFileDryRun() throws Exception {
        String path = System.getProperty("user.file");
        if (path == null) return;
        List<Branch> devBranches = new ArrayList<>();
        for (String[] b : new String[][]{{"BC0001", "HO PUNE"}, {"BC0002", "BANER BR"}, {"BC0003", "KOTHRUD BR"},
                {"BC0004", "SHIVAJI NAGAR BR"}, {"BC0005", "SWARGATE BR"}, {"BC0006", "MUMBAI BR"}, {"BC0007", "HADAPSAR BR"},
                {"BC0008", "SWARGATE TRANSPORT"}, {"BC0012", "LATUR"}}) devBranches.add(branch(b[0], b[1]));
        when(branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(company, BranchStatus.ACTIVE)).thenReturn(devBranches);
        try (InputStream in = new java.io.FileInputStream(path)) {
            Report r = service.preview(in);
            System.out.printf("REAL rows=%d create=%d exists=%d errors=%d%n", r.rows(), r.create(), r.exists(), r.errors());
            r.lines().forEach(l -> System.out.printf("REAL %-30s %-22s %-38s %s%n", l.username(), l.role(), l.email(),
                    l.action() == Action.ERROR ? "ERROR " + l.message() : l.branch()));
        }
    }
}
