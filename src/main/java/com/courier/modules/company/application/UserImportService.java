package com.courier.modules.company.application;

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
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Users → Import Users (owner, 2026-11-29): the old software's user list (Username, Name, Email, Contact No, UserType,
 * Branch Code) creates one user per row at their own branch.
 * <ul>
 *   <li>Branch: "BC0001--HO PUNE" → the branch with code BC0001 (else the name after "--").</li>
 *   <li>UserType: Delivery Boy → Delivery Operator, Staff → Booking Operator, Admin → Branch Manager.</li>
 *   <li>Sign-in: by username (spaces become dots: "MANAS BHALERAO" → manas.bhalerao). The email is used when only
 *       this row has it and no other user does; otherwise the user gets a placeholder address on the reserved
 *       {@code .invalid} domain, which never receives mail. The placeholder phone 9999999999 is not stored.</li>
 *   <li>Password: the default, which must be replaced at the first sign-in (V199).</li>
 *   <li>Re-upload safe: a username that already exists here is left as it is.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserImportService {

    public static final String DEFAULT_PASSWORD = "Pass@12345";
    static final String NO_EMAIL_DOMAIN = "no-email.invalid";
    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,100}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MAX_ROWS = 2000;
    static final List<String> REQUIRED = List.of("Username", "Name", "UserType", "Branch Code");

    public enum Action { CREATE, EXISTS, ERROR }

    public record Line(int row, String username, String name, String email, String emailNote, String mobile,
                       String role, String branch, Action action, String message) {
    }

    public record Report(boolean applied, int rows, int create, int exists, int errors, String defaultPassword,
                         List<Line> lines) {
    }

    record SheetRow(int row, String username, String name, String email, String mobile, String userType, String branch) {
    }

    private final BranchRepository branches;
    private final CompanyRoleRepository roles;
    private final CompanyUserRepository users;
    private final UserService userService;
    private final TransactionTemplate tx;

    /** Every row checked; nothing saved. */
    @PreAuthorize(COMPANY_ADMIN)
    public Report preview(InputStream file) throws IOException {
        Plan plan = plan(read(file));
        return report(plan.lines, false);
    }

    /** Creates the rows without errors, one by one (a refused row does not undo the others). */
    @PreAuthorize(COMPANY_ADMIN)
    public Report apply(InputStream file) throws IOException {
        Plan plan = plan(read(file));
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < plan.lines.size(); i++) {
            Line l = plan.lines.get(i);
            if (l.action() != Action.CREATE) { out.add(l); continue; }
            try {
                UserService.CreatedUser created = userService.create(plan.commands.get(i));
                UUID id = created.user().getId();
                tx.executeWithoutResult(s -> users.findById(id).ifPresent(u -> { u.setMustChangePassword(true); users.save(u); }));
                out.add(l);
            } catch (RuntimeException e) {
                out.add(new Line(l.row(), l.username(), l.name(), l.email(), l.emailNote(), l.mobile(), l.role(), l.branch(),
                        Action.ERROR, e.getMessage()));
            }
        }
        Report r = report(out, true);
        log.info("User list upload in company {}: {} created, {} already there, {} with errors",
                CompanyContext.getCompanyId().orElse(null), r.create(), r.exists(), r.errors());
        return r;
    }

    // ------------------------------------------------------------------ planning

    private record Plan(List<Line> lines, Map<Integer, CreateUserCommand> commands) {
    }

    private Plan plan(List<SheetRow> rows) {
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        List<Branch> active = branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(companyId, BranchStatus.ACTIVE);
        Map<String, UUID> roleIds = new HashMap<>();
        for (CompanyRole r : roles.findAllByOrderByRoleCodeAsc()) {
            if (companyId.equals(r.getCompanyId())) roleIds.putIfAbsent(r.getRoleCode(), r.getId());
        }
        Map<String, Integer> emailCount = new HashMap<>();
        for (SheetRow r : rows) {
            String e = cleanEmail(r.email());
            if (e != null) emailCount.merge(e, 1, Integer::sum);
        }

        List<Line> lines = new ArrayList<>();
        Map<Integer, CreateUserCommand> commands = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (SheetRow r : rows) {
            String username = username(r.username());
            String name = trim(r.name());
            String roleCode = roleCode(r.userType());
            Branch branch = branch(r.branch(), active);
            String mobile = mobile(r.mobile());
            String email = cleanEmail(r.email());
            String role = roleLabel(roleCode);
            String branchLabel = branch == null ? trim(r.branch()) : branch.getBranchCode() + " " + branch.getBranchName();
            String error = null;
            if (username == null) error = "Username \"" + trim(r.username()) + "\" needs at least 3 letters or digits.";
            else if (!seen.add(username)) error = "Username " + username + " is twice in this sheet.";
            else if (name == null) error = "No Name.";
            else if (roleCode == null) error = "UserType \"" + trim(r.userType()) + "\" is not Delivery Boy, Staff or Admin.";
            else if (!roleIds.containsKey(roleCode)) error = "There is no " + role + " role in this company.";
            else if (branch == null) error = "No active branch with code \"" + trim(r.branch()) + "\".";

            if (error == null) {
                var existing = users.findByUsername(username);
                if (existing.isPresent()) {
                    boolean ours = companyId.equals(existing.get().getCompanyId());
                    lines.add(new Line(r.row(), username, name, existing.get().getEmail(), null, mobile, role, branchLabel,
                            ours ? Action.EXISTS : Action.ERROR,
                            ours ? "Already a user here; left as it is." : "Username " + username + " is taken; change it in the sheet."));
                    continue;
                }
            }
            String note = null;
            String useEmail = email;
            if (error == null) {
                if (email == null) { useEmail = placeholder(username); note = "No email: signs in with the username."; }
                else if (emailCount.getOrDefault(email, 0) > 1) { useEmail = placeholder(username); note = "Email shared with other rows: signs in with the username."; }
                else if (users.isEmailTaken(companyId, email, null)) { useEmail = placeholder(username); note = "Email already used by another user: signs in with the username."; }
            }
            if (error != null) {
                lines.add(new Line(r.row(), username == null ? trim(r.username()) : username, name, email, null, mobile, role,
                        branchLabel, Action.ERROR, error));
                continue;
            }
            String[] names = splitName(name);
            commands.put(lines.size(), new CreateUserCommand(null, null, names[0], null, names[1], name, useEmail, username,
                    mobile, null, DEFAULT_PASSWORD, null, null, role, null, null, null, null, branch.getId(), null, null,
                    "Created from the user list upload", List.of(roleIds.get(roleCode))));
            lines.add(new Line(r.row(), username, name, useEmail, note, mobile, role, branchLabel, Action.CREATE, null));
        }
        return new Plan(lines, commands);
    }

    private static Report report(List<Line> lines, boolean applied) {
        int create = 0, exists = 0, errors = 0;
        for (Line l : lines) {
            switch (l.action()) {
                case CREATE -> create++;
                case EXISTS -> exists++;
                case ERROR -> errors++;
            }
        }
        return new Report(applied, lines.size(), create, exists, errors, DEFAULT_PASSWORD, lines);
    }

    // ------------------------------------------------------------------ reading

    static List<SheetRow> read(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw new BusinessRuleException("The sheet is empty.");
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) {
                String h = text(c, fmt);
                if (h != null) col.putIfAbsent(key(h), c.getColumnIndex());
            }
            List<String> missing = REQUIRED.stream().filter(h -> !col.containsKey(key(h))).toList();
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("This is not a user list: column(s) " + String.join(", ", missing)
                        + " missing. Columns: Username, Name, Email, Contact No, UserType, Branch Code.");
            }
            List<SheetRow> rows = new ArrayList<>();
            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                java.util.function.Function<String, String> g = h -> {
                    Integer i = col.get(key(h));
                    return i == null ? null : text(row.getCell(i), fmt);
                };
                if (g.apply("Username") == null && g.apply("Name") == null) continue;
                if (rows.size() >= MAX_ROWS) throw new BusinessRuleException("At most " + MAX_ROWS + " users per upload.");
                rows.add(new SheetRow(r + 1, g.apply("Username"), g.apply("Name"), g.apply("Email"),
                        col.containsKey(key("Contact No")) ? g.apply("Contact No") : g.apply("Mobile"),
                        g.apply("UserType"), g.apply("Branch Code")));
            }
            if (rows.isEmpty()) throw new BusinessRuleException("The sheet has no users.");
            return rows;
        } catch (org.apache.poi.EmptyFileException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            throw new BusinessRuleException("Upload the user list as an Excel (.xlsx) file.");
        }
    }

    private static String key(String h) {
        return h.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String text(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        String v = c.getCellType() == CellType.NUMERIC
                ? BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString()
                : fmt.formatCellValue(c);
        v = v == null ? null : v.trim();
        return v == null || v.isEmpty() ? null : v;
    }

    // ------------------------------------------------------------------ mapping (package-private for tests)

    /** "MANAS BHALERAO" → manas.bhalerao; "Manas Bhalerao_SHANIVAR PETH" → manas.bhalerao_shanivar.peth. */
    static String username(String raw) {
        if (raw == null) return null;
        String u = raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", ".").replaceAll("[^a-z0-9._-]", "")
                .replaceAll("\\.{2,}", ".").replaceAll("^[._-]+|[._-]+$", "").replaceAll("\\.?-\\.?", "-");
        return USERNAME.matcher(u).matches() ? u : null;
    }

    static String roleCode(String userType) {
        String t = userType == null ? "" : userType.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return switch (t) {
            // A delivery boy / rider is a Delivery Person (own app login, own work only); a generic "delivery"
            // sheet row stays the office Delivery Operator role.
            case "deliveryboy", "deliveryperson", "rider" -> "DELIVERY_PERSON";
            case "delivery" -> "DELIVERY_OPERATOR";
            case "staff", "booking", "operator" -> "BOOKING_OPERATOR";
            case "admin", "branchadmin", "manager", "branchmanager" -> "BRANCH_MANAGER";
            default -> null;
        };
    }

    private static String roleLabel(String code) {
        if (code == null) return null;
        return switch (code) {
            case "DELIVERY_PERSON" -> "Delivery Person";
            case "DELIVERY_OPERATOR" -> "Delivery Operator";
            case "BOOKING_OPERATOR" -> "Booking Operator";
            case "BRANCH_MANAGER" -> "Branch Manager";
            default -> code;
        };
    }

    /** "BC0001--HO PUNE": by code (before "--"), else by name (after it). */
    static Branch branch(String raw, List<Branch> active) {
        if (raw == null) return null;
        String[] parts = raw.split("--", 2);
        String code = parts[0].trim();
        for (Branch b : active) if (b.getBranchCode() != null && b.getBranchCode().equalsIgnoreCase(code)) return b;
        String name = (parts.length > 1 ? parts[1] : parts[0]).trim();
        for (Branch b : active) if (b.getBranchName() != null && b.getBranchName().trim().equalsIgnoreCase(name)) return b;
        return null;
    }

    /** Digits only; the placeholder 9999999999 and anything that is not a phone number are dropped. */
    static String mobile(String raw) {
        if (raw == null) return null;
        String d = raw.replaceAll("[^0-9+]", "");
        if (d.length() < 7 || d.length() > 15 || d.replaceAll("\\D", "").matches("(\\d)\\1+")) return null;
        return d;
    }

    static String cleanEmail(String raw) {
        if (raw == null) return null;
        String e = raw.trim().toLowerCase(Locale.ROOT);
        return EMAIL.matcher(e).matches() ? e : null;
    }

    static String placeholder(String username) {
        return username + "@" + NO_EMAIL_DOMAIN;
    }

    static String[] splitName(String name) {
        String n = name.trim().replaceAll("\\s+", " ");
        int sp = n.indexOf(' ');
        return sp < 0 ? new String[]{n, null} : new String[]{n.substring(0, sp), n.substring(sp + 1)};
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
