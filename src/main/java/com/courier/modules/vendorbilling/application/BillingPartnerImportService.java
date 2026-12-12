package com.courier.modules.vendorbilling.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.application.CoLoaderService;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.Constitution;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.excel.ExcelSheet;
import com.courier.shared.excel.ExcelSheet.ExcelRow;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Partners from an Excel sheet: preview lists every row's problems, import saves only the valid rows. A row creates a
 * partner, or updates the one with the same name. The vendor role links an existing Pickup-Delivery Partner branch by
 * code; the co-loader role links the co-loader of that name, creating it when missing. Bank accounts are not imported:
 * each one goes through approval.
 */
@Service
@RequiredArgsConstructor
public class BillingPartnerImportService {

    static final int MAX_ROWS = 2000;
    static final List<String> REQUIRED = List.of("Name|Partner Name", "Role|Roles");
    /** Stands in for a co-loader the import will create, so the "has a role" check passes in preview. */
    private static final UUID TO_CREATE = new UUID(0, 0);

    private final BillingPartnerService partnersService;
    private final BillingPartnerRepository partners;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;
    private final CoLoaderService coLoaderService;
    private final AuditService audit;

    public enum Action { CREATE, UPDATE, ERROR }

    public record Line(int row, String name, String role, Action action, boolean createsCoLoader, List<String> problems) {
    }

    public record Report(boolean applied, int rows, int create, int update, int errors, List<Line> lines) {
    }

    private record Planned(Line line, PartnerCommand command, UUID existingId, String coLoaderToCreate,
                           String contactPerson, String mobile) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(BillingPartnerService.ADMIN)
    public Report preview(InputStream in) throws IOException {
        return report(plan(in), false);
    }

    @Transactional
    @PreAuthorize(BillingPartnerService.ADMIN)
    public Report apply(InputStream in) throws IOException {
        List<Planned> plan = plan(in);
        for (Planned p : plan) {
            if (p.line().action() == Action.ERROR) continue;
            PartnerCommand cmd = p.command();
            if (p.coLoaderToCreate() != null) {
                CoLoader made = coLoaderService.create(p.coLoaderToCreate(), p.contactPerson(), p.mobile(), null);
                cmd = withCoLoader(cmd, made.getId());
            }
            if (p.existingId() == null) partnersService.create(cmd);
            else partnersService.update(p.existingId(), cmd);
        }
        Report r = report(plan, true);
        audit.record(AuditAction.BILLING_PARTNER_IMPORTED, "BillingPartner", null,
                Map.of("rows", r.rows(), "created", r.create(), "updated", r.update(), "errors", r.errors()));
        return r;
    }

    private List<Planned> plan(InputStream in) throws IOException {
        UUID companyId = CompanyContext.requireCompanyId();
        ExcelSheet sheet = ExcelSheet.read(in, "partner list", REQUIRED, MAX_ROWS);
        Map<String, Branch> branchByCode = branches.findAllOfType(companyId, BranchType.PICKUP_DELIVERY_PARTNER).stream()
                .collect(Collectors.toMap(b -> b.getBranchCode().trim().toUpperCase(Locale.ROOT), Function.identity(), (a, b) -> a));
        Map<String, CoLoader> coLoaderByKey = coLoaders.list(companyId, true).stream()
                .collect(Collectors.toMap(c -> BillingPartner.keyOf(c.getName()), Function.identity(), (a, b) -> a));
        Set<String> namesInFile = new HashSet<>();
        Set<String> mobilesInFile = new HashSet<>();
        Map<String, String> coLoadersToCreate = new HashMap<>();
        List<Planned> out = new ArrayList<>();
        for (ExcelRow row : sheet.rows()) {
            out.add(planRow(row, companyId, branchByCode, coLoaderByKey, namesInFile, mobilesInFile, coLoadersToCreate));
        }
        return out;
    }

    private Planned planRow(ExcelRow row, UUID companyId, Map<String, Branch> branchByCode,
                            Map<String, CoLoader> coLoaderByKey, Set<String> namesInFile, Set<String> mobilesInFile,
                            Map<String, String> coLoadersToCreate) {
        String name = BillingPartnerService.clean(row.text("Name", "Partner Name"), 1000);
        String roleText = row.text("Role", "Roles");
        boolean vendor = false;
        boolean coLoader = false;
        if (roleText == null) row.problem("Enter the role: Vendor, Co-loader or Both.");
        else {
            switch (ExcelSheet.key(roleText)) {
                case "vendor" -> vendor = true;
                case "coloader" -> coLoader = true;
                case "both", "vendorcoloader", "coloadervendor" -> { vendor = true; coLoader = true; }
                default -> row.problem("Role must be Vendor, Co-loader or Both: " + roleText);
            }
        }
        UUID vendorBranchId = null;
        if (vendor) {
            String code = row.text("Vendor Branch Code", "Branch Code");
            if (code == null) row.problem("A vendor needs its Pickup-Delivery Partner branch code (Vendor Branch Code).");
            else {
                Branch b = branchByCode.get(code.trim().toUpperCase(Locale.ROOT));
                if (b == null) row.problem("No Pickup-Delivery Partner branch has code " + code + ".");
                else vendorBranchId = b.getId();
            }
        }
        UUID coLoaderId = null;
        String coLoaderToCreate = null;
        if (coLoader) {
            String clName = Optional.ofNullable(BillingPartnerService.clean(row.text("Co-loader Name", "Coloader Name"), 150))
                    .orElse(name == null ? null : BillingPartnerService.clean(name, 150));
            if (clName != null) {
                CoLoader existing = coLoaderByKey.get(BillingPartner.keyOf(clName));
                if (existing != null) coLoaderId = existing.getId();
                else if (coLoadersToCreate.putIfAbsent(BillingPartner.keyOf(clName), clName) != null) {
                    row.problem("Co-loader " + clName + " appears on two rows.");
                } else {
                    coLoaderToCreate = clName;
                    coLoaderId = TO_CREATE;
                }
            }
        }
        PartnerCommand cmd = new PartnerCommand(name, vendorBranchId, coLoaderId,
                row.text("Contact Person"), row.text("Mobile", "Mobile No", "Phone"), row.text("Email"), row.text("City"),
                row.yesNo("Pickup From Office", false), row.integer("Credit Days"), row.text("Notes", "Remarks"),
                row.text("GSTIN", "GST Number"),
                row.choice("Vendor GST Type", GstType.class).orElse(null), row.decimal("Vendor GST Rate"),
                row.choice("Co-loader GST Type", GstType.class).orElse(null), row.decimal("Co-loader GST Rate"),
                row.text("PAN"), row.choice("Constitution", Constitution.class).orElse(null),
                row.text("TDS Section"), row.decimal("TDS Rate"), null, null,
                row.yesNo("TDS Exempt", false), row.text("TDS Exempt Reason"), null);

        List<String> problems = new ArrayList<>(row.problems());
        // The Role column's own checks already explain a missing link, so skip the form's generic message.
        problems.addAll(BillingPartnerService.problems(cmd).stream()
                .filter(p -> !p.startsWith("Choose its role")).toList());
        UUID existingId = null;
        if (name != null) {
            String key = BillingPartner.keyOf(name);
            if (!namesInFile.add(key)) problems.add("Partner " + name + " appears on two rows.");
            existingId = partners.findByNameKey(companyId, key).map(BillingPartner::getId).orElse(null);
        }
        String mobile = BillingPartnerService.digits(cmd.mobile());
        if (mobile != null && !mobilesInFile.add(mobile)) problems.add("Mobile " + mobile + " appears on two rows.");
        if (problems.isEmpty()) {
            PartnerCommand forCheck = coLoaderToCreate == null ? cmd : withCoLoader(cmd, null);
            problems.addAll(partnersService.conflicts(forCheck, existingId).stream()
                    .filter(p -> !p.startsWith("A partner named")).toList()); // same name = this row updates it
        }
        Action action = !problems.isEmpty() ? Action.ERROR : existingId == null ? Action.CREATE : Action.UPDATE;
        Line line = new Line(row.rowNumber(), name, roleText, action, coLoaderToCreate != null && problems.isEmpty(),
                List.copyOf(problems));
        return new Planned(line, cmd, existingId, problems.isEmpty() ? coLoaderToCreate : null, cmd.contactPerson(), mobile);
    }

    private static PartnerCommand withCoLoader(PartnerCommand c, UUID coLoaderId) {
        return new PartnerCommand(c.name(), c.vendorBranchId(), coLoaderId, c.contactPerson(), c.mobile(), c.email(),
                c.city(), c.pickupFromOffice(), c.creditDays(), c.notes(), c.gstin(), c.vendorGstType(), c.vendorGstRate(),
                c.coLoaderGstType(), c.coLoaderGstRate(), c.pan(), c.constitution(), c.tdsSection(), c.tdsRate(),
                c.tdsSingleThreshold(), c.tdsAnnualThreshold(), c.tdsExempt(), c.tdsExemptReason(), c.carryNegativeBalance());
    }

    private static Report report(List<Planned> plan, boolean applied) {
        List<Line> lines = plan.stream().map(Planned::line).toList();
        int create = (int) lines.stream().filter(l -> l.action() == Action.CREATE).count();
        int update = (int) lines.stream().filter(l -> l.action() == Action.UPDATE).count();
        return new Report(applied, lines.size(), create, update, lines.size() - create - update, lines);
    }
}
