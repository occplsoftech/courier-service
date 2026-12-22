package com.courier.modules.company.application.legacy;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.command.CreateBranchCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.application.PincodeService;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Import old branches (owner, 2026-11-29): the old software's branch master (Sr., Branch Name, Branch Code, Email,
 * Contact No, Address, City, State, Pincode, GST Number, Contact Person).
 * <ul>
 *   <li>Each old branch is matched to a branch here — the admin's pick, else the same code, else the same name (without
 *       "BR" / "Branch") — or created as a new branch (with its branch login, as when one is added by hand).</li>
 *   <li>The old code becomes the branch code, also on a matched branch (new AWB numbers use it; old ones keep theirs).
 *       A matched branch keeps its name; only its empty fields are filled.</li>
 *   <li>City, district and state come from the pincode master for the branch's pincode (the old sheet's city is often
 *       wrong); the sheet's are used when the pincode is not on file. PAN from the GST.</li>
 *   <li>The last column (Contact Person) is the branch's user: a new branch's login is created in that name (with the
 *       branch's contact number); it is also noted in the remarks.</li>
 *   <li>A new branch's login is the sheet's Email (owner, 2026-12-21), unless it is already a login or repeats in the
 *       sheet: then the made-up branch-code address, with a warning. Its Contact No is the login's mobile, so the
 *       branch can also sign in with the number.</li>
 *   <li>Every new branch login (role Branch Manager) gets the default password {@link #DEFAULT_PASSWORD} and must set
 *       its own at first sign-in (owner, 2026-12-21: one known password to hand out, as with the user list upload).</li>
 *   <li>Running it again changes nothing twice.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegacyBranchImportService {

    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final Pattern GST = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$");
    /** A choice meaning "create it as a new branch", even if one here looks the same. */
    public static final String NEW = "NEW";
    /** The old branch master's columns, as the template writes them (read by name, any order, any case). */
    public static final List<String> COLUMNS = List.of("Sr.", "Branch Name", "Branch Code", "Email", "Contact No", "Address",
            "City", "State", "Pincode", "GST Number", "Contact Person");
    /** A new branch login's first password; the login screen makes the user replace it before anything else. */
    public static final String DEFAULT_PASSWORD = com.courier.modules.company.application.UserImportService.DEFAULT_PASSWORD;

    public enum Action { CREATE, UPDATE, UNCHANGED, ERROR }

    public record Line(int row, String oldCode, String oldName, Action action, String branchId, String branchCode,
                       String branchName, String city, String district, String state, String message, List<String> warnings,
                       String login, String temporaryPassword) {
    }

    public record Option(String id, String code, String name) {
    }

    public record Report(boolean applied, int rows, int create, int update, int unchanged, int errors, List<Option> branches,
                         List<Line> lines, String defaultPassword) {
    }

    record OldBranch(int row, String name, String code, String email, String phone, String address, String city,
                     String state, String pincode, String gst, String contact) {
    }

    private final BranchService branchService;
    private final BranchRepository branches;
    private final PincodeService pincodes;
    private final AuditService auditService;
    private final com.courier.modules.company.domain.CompanyUserRepository users;

    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public Report preview(InputStream file, Map<String, String> choices) throws IOException {
        return report(plan(read(file), choices), false);
    }

    @Transactional
    @PreAuthorize(COMPANY_ADMIN)
    public Report apply(InputStream file, Map<String, String> choices) throws IOException {
        Ctx ctx = plan(read(file), choices);
        for (Plan p : ctx.plans) {
            if (p.action == Action.CREATE) {
                BranchService.BranchCreation created = branchService.create(createCommand(p));
                p.branchId = created.branch().getId();
                p.login = created.userEmail();
                p.temporaryPassword = created.temporaryPassword();
                users.findById(created.userId()).ifPresent(u -> {
                    u.setMustChangePassword(true);
                    users.save(u);
                });
            } else if (p.action == Action.UPDATE) {
                fill(p);
            }
        }
        Report r = report(ctx, true);
        log.info("Old branch import in company {}: {} added, {} updated, {} unchanged, {} errors",
                ctx.companyId, r.create(), r.update(), r.unchanged(), r.errors());
        return r;
    }

    // ------------------------------------------------------------------------------------------------ planning

    static final class Plan {
        final OldBranch r;
        Action action;
        String message;
        final List<String> warnings = new ArrayList<>();
        Branch existing;
        UUID branchId;
        String code;
        String name;
        String email;
        String mobile;
        String address;
        String city;
        String district;
        String state;
        String pincode;
        String gst;
        String pan;
        String remarks;
        /** A new branch's login, shown once on the import result (as when a branch is added by hand). */
        String login;
        String temporaryPassword;
        /** The new branch's login e-mail: the sheet's, else null (the made-up branch-code address). */
        String loginEmail;

        Plan(OldBranch r) {
            this.r = r;
        }
    }

    static final class Ctx {
        UUID companyId;
        List<Branch> ours = List.of();
        /** Login e-mails already given to a new branch in this sheet, with its row. */
        final Map<String, Integer> loginEmails = new HashMap<>();
        final List<Plan> plans = new ArrayList<>();
    }

    private Ctx plan(List<OldBranch> rows, Map<String, String> choices) {
        Ctx ctx = new Ctx();
        ctx.companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        ctx.ours = branches.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(ctx.companyId, BranchStatus.ACTIVE);
        Map<String, String> picks = new HashMap<>();
        (choices == null ? Map.<String, String>of() : choices).forEach((k, v) -> {
            if (k != null && v != null && !v.isBlank()) picks.put(Branch.normaliseCode(k), v.trim());
        });
        Map<String, Plan> byOldCode = new HashMap<>();
        Map<UUID, Plan> claimed = new HashMap<>();
        for (OldBranch r : rows) {
            Plan p = new Plan(r);
            ctx.plans.add(p);
            p.code = Branch.normaliseCode(r.code());
            p.name = r.name() == null ? null : r.name().replaceAll("\\s+", " ").trim();
            if (p.code == null || p.name == null) {
                error(p, p.code == null ? "No Branch Code." : "No Branch Name.");
                continue;
            }
            if (!CODE.matcher(p.code).matches()) {
                error(p, "Branch Code \"" + r.code() + "\" is not 3-50 letters / digits.");
                continue;
            }
            if (byOldCode.containsKey(p.code)) {
                error(p, "Same code as row " + byOldCode.get(p.code).r.row() + ".");
                continue;
            }
            byOldCode.put(p.code, p);
            values(p);

            String pick = picks.get(p.code);
            Branch match = null;
            if (pick != null && !pick.equals(NEW)) {
                match = ctx.ours.stream().filter(b -> b.getId().toString().equals(pick)).findFirst().orElse(null);
                if (match == null) {
                    error(p, "The branch chosen for " + p.code + " is not an active branch here.");
                    continue;
                }
            } else if (pick == null) {
                match = ctx.ours.stream().filter(b -> b.getBranchCode().equalsIgnoreCase(p.code)).findFirst()
                        .orElseGet(() -> ctx.ours.stream().filter(b -> nameKey(b.getBranchName()).equals(nameKey(p.name))
                                && !nameKey(p.name).isEmpty()).findFirst().orElse(null));
            }
            if (match != null && claimed.containsKey(match.getId())) {
                error(p, "Branch " + match.getBranchName() + " is already taken by old " + claimed.get(match.getId()).code + ".");
                continue;
            }
            Branch taken = codeOwner(ctx, p.code);
            if (taken != null && (match == null || !taken.getId().equals(match.getId()))) {
                error(p, "Code " + p.code + " already belongs to branch " + taken.getBranchName() + " here: match the old branch to it, or change that branch's code.");
                continue;
            }
            if (match == null) {
                p.action = Action.CREATE;
                p.loginEmail = loginEmail(ctx, p);
                String who = p.r.contact() == null || p.r.contact().isBlank() ? "" : " for " + p.r.contact().trim();
                p.message = "New branch; its login" + who + ": "
                        + (p.loginEmail != null ? p.loginEmail : "a made-up branch-code address")
                        + (p.mobile != null ? " or mobile " + p.mobile : "") + ", password " + DEFAULT_PASSWORD + ".";
            } else {
                p.existing = match;
                p.branchId = match.getId();
                List<String> changes = changes(p, match);
                p.action = changes.isEmpty() ? Action.UNCHANGED : Action.UPDATE;
                p.message = (changes.isEmpty() ? "Already here as " + match.getBranchName() + "."
                        : "Matched to " + match.getBranchName() + " (" + match.getBranchCode() + "): " + String.join(", ", changes) + ".");
                claimed.put(match.getId(), p);
            }
        }
        return ctx;
    }

    private static Branch codeOwner(Ctx ctx, String code) {
        return ctx.ours.stream().filter(b -> b.getBranchCode().equalsIgnoreCase(code)).findFirst().orElse(null);
    }

    /** What a matched branch would get: its code, and its empty fields. */
    private static List<String> changes(Plan p, Branch b) {
        List<String> c = new ArrayList<>();
        if (!b.getBranchCode().equalsIgnoreCase(p.code)) c.add("code " + b.getBranchCode() + " → " + p.code);
        if (blank(b.getEmail()) && p.email != null) c.add("e-mail");
        if (blank(b.getMobile()) && p.mobile != null) c.add("mobile");
        if (blank(b.getAddressLine1()) && p.address != null) c.add("address");
        if (blank(b.getCity()) && p.city != null) c.add("city");
        if (blank(b.getDistrict()) && p.district != null) c.add("district");
        if (blank(b.getState()) && p.state != null) c.add("state");
        if (blank(b.getPostalCode()) && p.pincode != null) c.add("pincode");
        if (blank(b.getGstNumber()) && p.gst != null) c.add("GST");
        if (blank(b.getRemarks()) && p.remarks != null) c.add("branch user name in remarks");
        return c;
    }

    private void values(Plan p) {
        OldBranch r = p.r;
        String email = r.email() == null ? null : r.email().trim().toLowerCase(Locale.ROOT);
        if (email != null && EMAIL.matcher(email).matches()) p.email = email;
        else if (email != null) p.warnings.add("E-mail \"" + r.email() + "\" is not an e-mail: left out.");
        p.mobile = mobile(r.phone());
        if (r.phone() != null && p.mobile == null) p.warnings.add("Contact No \"" + r.phone() + "\" is not 10 digits: left out.");
        p.address = cut(clean(r.address()), 255);
        if (p.address == null) p.warnings.add("No address.");
        String pin = r.pincode() == null ? null : r.pincode().replaceAll("\\D", "");
        p.pincode = pin != null && pin.length() == 6 ? pin : null;
        Optional<PincodeGeography> geo = p.pincode == null ? Optional.empty() : pincodes.geography(p.pincode);
        if (geo.isPresent()) {
            PincodeGeography g = geo.get();
            p.city = cut(g.cityName(), 100);
            p.district = cut(g.districtName(), 100);
            p.state = cut(g.stateName(), 100);
            if (r.city() != null && p.city != null && !norm(p.city).contains(norm(r.city())) && !norm(r.city()).contains(norm(p.city))) {
                p.warnings.add("Old city " + r.city().trim() + " → " + p.city + " (pincode " + p.pincode + ").");
            }
        } else {
            p.city = cut(clean(r.city()), 100);
            p.state = cut(clean(r.state()), 100);
            p.warnings.add(p.pincode == null ? "Pincode \"" + r.pincode() + "\" is not 6 digits." : "Pincode " + p.pincode + " is not in the pincode master: the sheet's city and state are used.");
        }
        p.gst = r.gst() == null ? null : r.gst().trim().toUpperCase(Locale.ROOT);
        if (p.gst != null && !GST.matcher(p.gst).matches()) {
            p.warnings.add("GST \"" + r.gst() + "\" is not a valid GSTIN: left out.");
            p.gst = null;
        }
        if (p.gst == null) p.warnings.add("No GST number.");
        else p.pan = p.gst.substring(2, 12);
        p.remarks = r.contact() == null || r.contact().isBlank() ? null : "Branch user: " + r.contact().trim() + " (old software).";
    }

    private CreateBranchCommand createCommand(Plan p) {
        return new CreateBranchCommand(p.code, cut(p.name, 150), BranchType.BRANCH, p.email, p.mobile, null, null,
                p.address, null, "India", p.state, p.city, p.district, null, p.pincode, null, null, null, null, null,
                null, null, null, null, null, null, null, p.remarks, p.gst, p.pan, null, null, null, null, null, null, null,
                branchUser(p));
    }

    /** The branch's login in the old sheet's user name (Contact Person); its address is made up from the branch code. */
    static CreateBranchCommand.NewBranchUser branchUser(Plan p) {
        String name = p.r.contact() == null ? null : p.r.contact().replaceAll("\\s+", " ").trim();
        if (name == null || name.isEmpty()) {
            // No name: the branch's own name is used for the login, still with the default password.
            return new CreateBranchCommand.NewBranchUser(p.loginEmail, null, null, p.mobile, DEFAULT_PASSWORD);
        }
        int space = name.indexOf(' ');
        String first = cut(space < 0 ? name : name.substring(0, space), 100);
        String last = cut(space < 0 ? "-" : name.substring(space + 1), 100);
        return new CreateBranchCommand.NewBranchUser(p.loginEmail, first, last, p.mobile, DEFAULT_PASSWORD);
    }

    /** The sheet's e-mail as the login, if no login has it yet and no earlier row of the sheet took it. */
    private String loginEmail(Ctx ctx, Plan p) {
        if (p.email == null) return null;
        String email = p.email.trim().toLowerCase(Locale.ROOT);
        Integer row = ctx.loginEmails.get(email);
        if (row != null) {
            p.warnings.add("Login e-mail " + email + " is already the login of row " + row + ": a made-up address is used.");
            return null;
        }
        if (users.findByEmail(email).isPresent()) {
            p.warnings.add("Login e-mail " + email + " is already a login here: a made-up address is used.");
            return null;
        }
        ctx.loginEmails.put(email, p.r.row());
        return email;
    }

    /** A matched branch: the old code, and its empty fields. */
    private void fill(Plan p) {
        Branch b = branches.findByIdWithinCompany(p.branchId, CompanyContext.getCompanyId().orElseThrow()).orElseThrow();
        String before = b.getBranchCode();
        b.setBranchCode(p.code);
        if (blank(b.getEmail()) && p.email != null) b.setEmail(p.email);
        if (blank(b.getMobile()) && p.mobile != null) b.setMobile(p.mobile);
        if (blank(b.getAddressLine1()) && p.address != null) b.setAddressLine1(p.address);
        if (blank(b.getCity()) && p.city != null) b.setCity(p.city);
        if (blank(b.getDistrict()) && p.district != null) b.setDistrict(p.district);
        if (blank(b.getState()) && p.state != null) b.setState(p.state);
        if (blank(b.getPostalCode()) && p.pincode != null) b.setPostalCode(p.pincode);
        if (blank(b.getGstNumber()) && p.gst != null) {
            b.setGstNumber(p.gst);
            if (blank(b.getPanNumber())) b.setPanNumber(p.pan);
        }
        if (blank(b.getRemarks()) && p.remarks != null) b.setRemarks(p.remarks);
        branches.save(b);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("branchCode", p.code);
        d.put("previousCode", before);
        d.put("source", "old software branch import");
        auditService.record(AuditAction.BRANCH_UPDATED, "Branch", b.getId(), d);
    }

    // ------------------------------------------------------------------------------------------------ report

    private static Report report(Ctx ctx, boolean applied) {
        List<Line> lines = ctx.plans.stream().map(p -> new Line(p.r.row(), p.code, p.name, p.action,
                p.branchId == null ? null : p.branchId.toString(),
                p.existing == null ? null : p.existing.getBranchCode(), p.existing == null ? null : p.existing.getBranchName(),
                p.city, p.district, p.state, p.message, List.copyOf(p.warnings), p.login, p.temporaryPassword)).toList();
        return new Report(applied, lines.size(), count(lines, Action.CREATE), count(lines, Action.UPDATE),
                count(lines, Action.UNCHANGED), count(lines, Action.ERROR),
                ctx.ours.stream().map(b -> new Option(b.getId().toString(), b.getBranchCode(), b.getBranchName())).toList(), lines,
                DEFAULT_PASSWORD);
    }

    private static int count(List<Line> lines, Action a) {
        return (int) lines.stream().filter(l -> l.action() == a).count();
    }

    // ------------------------------------------------------------------------------------------------ sheet

    /**
     * A blank branch master to fill: the "Branches" sheet (headers only, every column text so codes, numbers and pincodes
     * keep their leading zeros) and an "Example and notes" sheet that is never imported.
     */
    @PreAuthorize(COMPANY_ADMIN)
    public byte[] template() {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.CellStyle bold = wb.createCellStyle();
            org.apache.poi.ss.usermodel.Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            org.apache.poi.ss.usermodel.CellStyle text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));
            int[] widths = {6, 24, 14, 26, 14, 36, 14, 16, 10, 20, 22};

            Sheet branchesSheet = wb.createSheet("Branches");
            Sheet notes = wb.createSheet("Example and notes");
            for (Sheet sh : List.of(branchesSheet, notes)) {
                Row h = sh.createRow(0);
                for (int i = 0; i < COLUMNS.size(); i++) {
                    Cell c = h.createCell(i);
                    c.setCellValue(COLUMNS.get(i));
                    c.setCellStyle(bold);
                    sh.setColumnWidth(i, widths[i] * 256);
                    sh.setDefaultColumnStyle(i, text);
                }
                sh.createFreezePane(0, 1);
            }
            String[] example = {"1", "Kothrud BR", "BC0003", "kothrud@example.com", "9876543210", "Shop 4, Paud Road, Kothrud",
                    "Pune", "Maharashtra", "411038", "27ABCDE1234F1Z5", "Ramesh Patil"};
            Row ex = notes.createRow(1);
            for (int i = 0; i < example.length; i++) ex.createCell(i).setCellValue(example[i]);
            List<String> lines = List.of(
                    "Fill the Branches sheet, one branch per row. This sheet is never imported.",
                    "Required: Branch Name and Branch Code. The rest may be blank. At most 500 branches per file.",
                    "City / district / state come from the pincode master when the pincode is on file.",
                    "Login: the branch signs in with its Email, or with its Contact No (10 digits).",
                    "No Email, or one that is already a login: a login address is made from the branch code.",
                    "Contact Person becomes the login user's name (else the branch name is used).",
                    "Every new branch login: role Branch Manager, password " + DEFAULT_PASSWORD
                            + ", to be changed at first sign-in.",
                    "Upload at Branches > Import Old Branches: every row is checked first, imported only when you confirm.");
            Row title = notes.createRow(3);
            title.createCell(0).setCellValue("Notes");
            title.getCell(0).setCellStyle(bold);
            for (int i = 0; i < lines.size(); i++) notes.createRow(4 + i).createCell(0).setCellValue(lines.get(i));
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the branch template", e);
        }
    }

    static List<OldBranch> read(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            if (wb.getNumberOfSheets() == 0) throw new BusinessRuleException("The file has no sheet.");
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw new BusinessRuleException("The sheet is empty.");
            Map<String, Integer> col = new HashMap<>();
            for (Cell c : header) col.putIfAbsent(fmt.formatCellValue(c).trim().toLowerCase(Locale.ROOT), c.getColumnIndex());
            for (String need : List.of("branch name", "branch code")) {
                if (!col.containsKey(need)) {
                    throw new BusinessRuleException("This does not look like the old branch master: no \"" + need + "\" column.");
                }
            }
            List<OldBranch> out = new ArrayList<>();
            for (int i = sheet.getFirstRowNum() + 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                java.util.function.Function<String, String> v = name -> {
                    Integer c = col.get(name);
                    if (c == null || row.getCell(c) == null) return null;
                    String s = fmt.formatCellValue(row.getCell(c)).trim();
                    return s.isEmpty() || s.equalsIgnoreCase("none") ? null : s;
                };
                if (v.apply("branch name") == null && v.apply("branch code") == null) continue;
                if (out.size() >= 500) throw new BusinessRuleException("At most 500 branches in one sheet.");
                out.add(new OldBranch(i + 1, v.apply("branch name"), v.apply("branch code"), v.apply("email"),
                        v.apply("contact no"), v.apply("address"), v.apply("city"), v.apply("state"), v.apply("pincode"),
                        v.apply("gst number"), v.apply("contact person")));
            }
            if (out.isEmpty()) throw new BusinessRuleException("The sheet has no branches.");
            return out;
        }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static void error(Plan p, String m) {
        p.action = Action.ERROR;
        p.message = m;
    }

    /** "KOTHRUD BR" / "Kothrud Branch" → "kothrud"; used to match an old branch to one here. */
    static String nameKey(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("\\b(br|branch|office|ho)\\b", " ").replaceAll("[^a-z0-9]", "");
    }

    static String mobile(String text) {
        if (text == null) return null;
        String d = text.replaceAll("\\D", "");
        if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        return d.length() == 10 && d.chars().distinct().count() > 1 ? d : null;
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.replaceAll("\\s+", " ").trim();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
