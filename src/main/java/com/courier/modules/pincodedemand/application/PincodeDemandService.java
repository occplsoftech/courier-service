package com.courier.modules.pincodedemand.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.pincodedemand.application.PincodeDemandQueries.Asked;
import com.courier.modules.pincodedemand.application.PincodeDemandQueries.Hits;
import com.courier.modules.pincodedemand.domain.PincodePlan;
import com.courier.modules.pincodedemand.domain.PincodePlanRepository;
import com.courier.modules.pincodedemand.domain.PincodePlanStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The monthly demand report: PIN codes asked for in a month that we did not serve, most asked first, with who could serve
 * them and what the office decided. {@link PincodePlanJob} switches a planned one on at its date.
 */
@Service
@RequiredArgsConstructor
public class PincodeDemandService {

    private static final String READ = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "', '"
            + Roles.HUB_MANAGER + "')";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final int MAX_PAGE = 100;

    private final PincodeDemandQueries queries;
    private final PincodePlanRepository plans;
    private final PincodeRepository pincodes;
    private final BranchRepository branches;
    private final BranchPincodeMappingRepository mappings;
    private final PincodePlanNotifier notifier;

    /** NOT_ON_FILE: not in the PIN code master. OFF: switched off. PART_OFF: only some services or areas asked for are off. */
    public enum Now {
        NOT_ON_FILE, OFF, PART_OFF, SERVED
    }

    /** OPEN: not served and nothing decided (or switching on failed). */
    public enum Show {
        OPEN, PLANNED, WATCH, SERVED
    }

    public record Plan(PincodePlanStatus status, UUID branchId, String branchName, LocalDate startsOn, String note) {
    }

    /** One request: who asked, where, and for which services (null when none was named). */
    public record Request(LocalDate askedOn, String source, String customer, String user, String branch, String products) {
    }

    /**
     * The closest branch that delivers now, and the PIN code it delivers there. {@code hub}: the hub that serves it, null when
     * it has none; {@code laneLive}: a co-loader lane into that hub is live.
     */
    public record Nearby(UUID branchId, String branchName, String pincode, boolean sameTaluka, boolean franchise, String hub,
                         boolean laneLive) {
    }

    /** {@code missing}: the areas and services asked for that are still off, when the PIN code itself is on. */
    public record DemandRow(int rank, String pincode, String area, String taluka, String district, String state, int requests,
                            int lastMonth, int customers, int staff, int portal, int website, int api, LocalDate lastAsked,
                            Now now, List<String> missing, Nearby nearby, Plan plan) {
    }

    /** {@code startsOn}: when a PIN code planned today is switched on. */
    public record Report(YearMonth month, LocalDate startsOn, int pincodes, int requests, Map<Show, Long> counts,
                         Page<DemandRow> rows) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Report report(YearMonth month, Show show, String search, int page, int size) {
        return build(month, show, search, Math.max(0, page), Math.min(MAX_PAGE, Math.max(1, size)));
    }

    /** Who asked for one PIN code in the month, newest first, at most 200. Names customers, so for the office only. */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<Request> requests(String pincode, YearMonth month) {
        return queries.requests(CompanyContext.requireCompanyId(), pincode, month.atDay(1), month.atEndOfMonth());
    }

    /** Switch the PIN code on from the 1st of next month, delivered by {@code branchId}. */
    @Transactional
    @PreAuthorize(ADMIN)
    public Plan switchOn(String pincode, UUID branchId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PincodeRepository.Place place = places(List.of(pincode)).get(pincode);
        if (place == null) {
            throw new BusinessRuleException("PIN code " + pincode + " is not in Masters yet. Add it under Masters → Pincode first.");
        }
        if (place.isServiceable()) {
            throw new BusinessRuleException("PIN code " + pincode + " is already switched on.");
        }
        Branch branch = branches.findByIdWithinCompany(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        if (!branch.isActive() || !branch.isAllowDelivery()) {
            throw new BusinessRuleException(branch.getBranchName() + " does not deliver. Choose another branch.");
        }
        UUID holder = mappings.findByCompanyIdAndPincodeId(companyId, place.getId()).map(BranchPincodeMapping::getBranchId).orElse(branchId);
        if (!holder.equals(branchId)) {
            throw new BusinessRuleException("PIN code " + pincode + " is already with " + branchName(holder, companyId)
                    + ". Choose that branch, or take the PIN code off it first.");
        }
        PincodePlan plan = plan(companyId, pincode);
        UUID before = plan.getStatus() == PincodePlanStatus.PLANNED ? plan.getBranchId() : null;
        plan.setStatus(PincodePlanStatus.PLANNED);
        plan.setBranchId(branchId);
        plan.setStartsOn(nextMonth());
        plan.setNote(null);
        plans.save(plan);
        if (!branchId.equals(before)) {
            if (before != null) {
                notifier.cancelled(companyId, before, pincode);
            }
            notifier.planned(companyId, branchId, pincode, plan.getStartsOn());
        }
        return view(plan, branch.getBranchName());
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public Plan watch(String pincode) {
        UUID companyId = CompanyContext.requireCompanyId();
        PincodePlan plan = plan(companyId, pincode);
        tellCancelled(plan);
        plan.setStatus(PincodePlanStatus.WATCH);
        plan.setBranchId(null);
        plan.setStartsOn(null);
        plan.setNote(null);
        plans.save(plan);
        return view(plan, null);
    }

    /** Back to undecided. Nothing happens when there is no decision. */
    @Transactional
    @PreAuthorize(ADMIN)
    public void clear(String pincode) {
        plans.findByCompanyIdAndPincode(CompanyContext.requireCompanyId(), pincode).ifPresent(plan -> {
            tellCancelled(plan);
            plan.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
            plans.save(plan);
        });
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public byte[] export(YearMonth month, Show show, String search) {
        List<DemandRow> rows = build(month, show, search, 0, Integer.MAX_VALUE).rows().getContent();
        String[] head = {"Rank", "PIN code", "Area", "Taluka", "District", "State", "Requests", "Month before", "Customers", "Counter",
                "Customer portal", "Website", "API", "Last asked", "Now", "Nearest branch", "Delivers at", "Hub", "Co-loader lane", "Decision", "Branch", "From"};
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Demand " + month);
            Font font = wb.createFont();
            font.setBold(true);
            CellStyle bold = wb.createCellStyle();
            bold.setFont(font);
            Row h = sheet.createRow(0);
            for (int i = 0; i < head.length; i++) {
                h.createCell(i).setCellValue(head[i]);
                h.getCell(i).setCellStyle(bold);
                sheet.setColumnWidth(i, 16 * 256);
            }
            for (DemandRow r : rows) {
                Object[] cells = {r.rank(), r.pincode(), r.area(), r.taluka(), r.district(), r.state(), r.requests(), r.lastMonth(),
                        r.customers(), r.staff(), r.portal(), r.website(), r.api(), r.lastAsked(), words(r),
                        r.nearby() == null ? null : r.nearby().branchName(), r.nearby() == null ? null : r.nearby().pincode(),
                        r.nearby() == null ? null : r.nearby().hub(),
                        r.nearby() == null || r.nearby().hub() == null ? null : r.nearby().laneLive() ? "Live" : "None live",
                        r.plan() == null ? null : words(r.plan().status()), r.plan() == null ? null : r.plan().branchName(),
                        r.plan() == null ? null : r.plan().startsOn()};
                Row x = sheet.createRow(sheet.getLastRowNum() + 1);
                for (int i = 0; i < cells.length; i++) {
                    if (cells[i] instanceof Integer n) {
                        x.createCell(i).setCellValue(n);
                    } else {
                        x.createCell(i).setCellValue(cells[i] == null ? "" : cells[i].toString());
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The report could not be written", e);
        }
    }

    // ---------------------------------------------------------------- helpers

    Report build(YearMonth month, Show show, String search, int page, int size) {
        UUID companyId = CompanyContext.requireCompanyId();
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        List<Hits> hits = queries.hits(companyId, from, to);
        Map<String, Integer> before = queries.hits(companyId, from.minusMonths(1), from.minusDays(1)).stream()
                .collect(Collectors.toMap(Hits::pincode, Hits::requests));
        Map<String, List<Asked>> asked = queries.asked(companyId, from, to).stream().collect(Collectors.groupingBy(Asked::pincode));
        Map<String, PincodeRepository.Place> places = places(hits.stream().map(Hits::pincode).toList());
        Map<String, PincodePlan> decided = plans.findByCompanyId(companyId).stream()
                .collect(Collectors.toMap(PincodePlan::getPincode, Function.identity()));
        Map<UUID, String> names = decided.values().stream().map(PincodePlan::getBranchId).filter(Objects::nonNull).distinct()
                .collect(Collectors.toMap(Function.identity(), b -> branchName(b, companyId)));

        List<DemandRow> all = new ArrayList<>();
        for (Hits h : hits) {
            PincodeRepository.Place p = places.get(h.pincode());
            List<Asked> what = asked.getOrDefault(h.pincode(), List.of());
            PincodePlan plan = decided.get(h.pincode());
            all.add(new DemandRow(all.size() + 1, h.pincode(), p == null ? null : p.getArea(), p == null ? null : p.getTaluka(),
                    p == null ? null : p.getDistrict(), p == null ? null : p.getState(), h.requests(), before.getOrDefault(h.pincode(), 0),
                    h.customers(), h.staff(), h.portal(), h.website(), h.api(), h.lastAsked(), now(what), missing(what), null,
                    plan == null ? null : view(plan, names.get(plan.getBranchId()))));
        }
        Map<Show, Long> counts = all.stream().collect(Collectors.groupingBy(PincodeDemandService::show, Collectors.counting()));
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<DemandRow> found = all.stream().filter(r -> show == null || show(r) == show)
                .filter(r -> q.isEmpty() || Stream.of(r.pincode(), r.area(), r.taluka(), r.district(), r.state())
                        .anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(q))).toList();
        List<DemandRow> shown = found.stream().skip((long) page * size).limit(size).toList();
        Map<String, Nearby> nearby = queries.nearby(companyId, shown.stream().filter(r -> r.now() == Now.OFF).map(DemandRow::pincode).toList());
        shown = shown.stream().map(r -> new DemandRow(r.rank(), r.pincode(), r.area(), r.taluka(), r.district(), r.state(), r.requests(),
                r.lastMonth(), r.customers(), r.staff(), r.portal(), r.website(), r.api(), r.lastAsked(), r.now(), r.missing(),
                nearby.get(r.pincode()), r.plan())).toList();
        return new Report(month, nextMonth(), all.size(), all.stream().mapToInt(DemandRow::requests).sum(), counts,
                new PageImpl<>(shown, PageRequest.of(page, size), found.size()));
    }

    static Now now(List<Asked> asked) {
        if (asked.stream().noneMatch(Asked::onFile)) {
            return Now.NOT_ON_FILE;
        }
        if (asked.stream().noneMatch(Asked::pincodeOn)) {
            return Now.OFF;
        }
        return missing(asked).isEmpty() ? Now.SERVED : Now.PART_OFF;
    }

    private static List<String> missing(List<Asked> asked) {
        return asked.stream().filter(a -> a.pincodeOn() && !a.on() && a.name() != null).map(Asked::name).distinct().sorted().toList();
    }

    static Show show(DemandRow r) {
        if (r.now() == Now.SERVED) {
            return Show.SERVED;
        }
        if (r.plan() != null && r.plan().status() == PincodePlanStatus.PLANNED && r.now() == Now.OFF) {
            return Show.PLANNED;
        }
        return r.plan() != null && r.plan().status() == PincodePlanStatus.WATCH ? Show.WATCH : Show.OPEN;
    }

    private Map<String, PincodeRepository.Place> places(List<String> codes) {
        return codes.isEmpty() ? Map.of() : CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                        () -> pincodes.findPlaces(GlobalMasters.PLATFORM_COMPANY_ID, codes)).stream()
                .collect(Collectors.toMap(PincodeRepository.Place::getCode, Function.identity(), (a, b) -> a));
    }

    private PincodePlan plan(UUID companyId, String pincode) {
        return plans.findByCompanyIdAndPincode(companyId, pincode).orElseGet(() -> {
            PincodePlan p = new PincodePlan();
            p.setCompanyId(companyId);
            p.setPincode(pincode);
            return p;
        });
    }

    /** The branch was told it gets this PIN code; tell it when that is off. */
    private void tellCancelled(PincodePlan plan) {
        if (plan.getStatus() == PincodePlanStatus.PLANNED) {
            notifier.cancelled(plan.getCompanyId(), plan.getBranchId(), plan.getPincode());
        }
    }

    private String branchName(UUID branchId, UUID companyId) {
        return branches.findByIdWithinCompany(branchId, companyId).map(Branch::getBranchName).orElse("another branch");
    }

    private static Plan view(PincodePlan p, String branchName) {
        return new Plan(p.getStatus(), p.getBranchId(), branchName, p.getStartsOn(), p.getNote());
    }

    private static LocalDate nextMonth() {
        return YearMonth.now(INDIA).plusMonths(1).atDay(1);
    }

    private static String words(DemandRow r) {
        return switch (r.now()) {
            case NOT_ON_FILE -> "Not in Masters";
            case OFF -> "Switched off";
            case PART_OFF -> "Off: " + String.join(", ", r.missing());
            case SERVED -> "Served now";
        };
    }

    private static String words(PincodePlanStatus s) {
        return switch (s) {
            case PLANNED -> "Switch on";
            case WATCH -> "Watch";
            case DONE -> "Switched on";
            case FAILED -> "Could not switch on";
        };
    }
}
