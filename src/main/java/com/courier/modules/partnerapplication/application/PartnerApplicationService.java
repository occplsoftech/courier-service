package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.DepartmentRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.partnerapplication.domain.ApprovalDecision;
import com.courier.modules.partnerapplication.domain.ApprovalStep;
import com.courier.modules.partnerapplication.domain.ClientService;
import com.courier.modules.partnerapplication.domain.FranchiseOwnership;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApproval;
import com.courier.modules.partnerapplication.domain.PartnerApplicationApprovalRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStepRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The admin app's side of "Join with us": list and read applications, move them through review and add notes. Only
 * the caller's own company's applications (the website's company); every change is written to the timeline.
 */
@Service
@RequiredArgsConstructor
public class PartnerApplicationService {

    static final String READ = "hasAuthority('PARTNER_APPLICATION_READ')";
    static final String UPDATE = "hasAuthority('PARTNER_APPLICATION_UPDATE')";
    private static final String ENTITY = "PartnerApplication";
    static final int MAX_EXPORT = 20_000;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    static final String[] EXPORT_HEADERS = {"Reference No", "Submitted (IST)", "Applicant Name", "Firm Name", "Mobile",
            "WhatsApp", "Email", "Franchise Type", "Status", "State", "District", "Taluka", "Zone", "City", "Area",
            "PIN Code", "Address", "Business Experience", "Logistics Experience", "Monthly Turnover", "Annual Income",
            "GST Number", "Udyam Number", "Has Office", "Office Area (sq ft)", "Has Vehicles", "Two Wheelers",
            "Three Wheelers", "Four Wheelers", "Staff Count", "Reason for Applying", "Mobile Verified (IST)",
            "Last Updated (IST)", "Owned By", "Location Tier", "Area Type", "Industry Served", "Nearest Airport",
            "Airport Distance (km)", "Existing Tie-ups", "Shipments per Day", "Key Shippers", "Map Link", "Heard of Us From",
            "Applied As", "Vehicle", "Driving Licence", "Android Phone", "Work Type", "Can Start", "Designation", "Ships What",
            "Usual Weight", "Services Needed", "Ships To"};

    private final PartnerApplicationRepository applications;
    private final PartnerApplicationPincodeRepository pincodes;
    private final PartnerApplicationHistoryRepository history;
    private final CompanyUserRepository users;
    private final PartnerApplicationApprovalRepository approvals;
    private final DepartmentRepository departments;
    private final BranchRepository branches;
    private final PartnerApplicationStepRepository onboarding;

    /** While in one of these, the three departments can approve or reject. */
    private static final Set<PartnerApplicationStatus> DECIDABLE = EnumSet.of(PartnerApplicationStatus.NEW,
            PartnerApplicationStatus.CONTACTED, PartnerApplicationStatus.SHORTLISTED, PartnerApplicationStatus.KYC_SUBMITTED);

    public record Criteria(PartnerApplicationStatus status, FranchiseType franchiseType, String q, Instant from, Instant to,
                           FranchiseOwnership ownership, LocationTier locationTier, PartnerApplicationKind kind) {
        static final Criteria ALL = new Criteria(null, null, null, null, null);

        public Criteria(PartnerApplicationStatus status, FranchiseType franchiseType, String q, Instant from, Instant to) {
            this(status, franchiseType, q, from, to, null, null, null);
        }
    }

    /** {@code branch}: the branch made from this application, null until then. */
    public record Detail(PartnerApplication application, List<PartnerApplicationPincode> pincodes, Branch branch) {
    }

    public record TimelineEntry(PartnerApplicationHistory entry, String changedByName) {
    }

    /** One of the three steps: its decision if made (null otherwise) and whether the caller may decide it now. */
    public record StepView(ApprovalStep step, ApprovalDecision decision, String remarks, UUID decidedBy,
                           String decidedByName, Instant decidedAt, boolean canDecide) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Page<PartnerApplication> search(Criteria criteria, Pageable pageable) {
        UUID companyId = requireCompany();
        return applications.findAll(matching(companyId, criteria == null ? Criteria.ALL : criteria),
                pageable);
    }

    /** The same filters and company scoping as {@link #search}, newest first, as an .xlsx (at most {@value #MAX_EXPORT} rows). */
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public byte[] export(Criteria criteria) {
        UUID companyId = requireCompany();
        List<PartnerApplication> rows = applications.findAll(
                matching(companyId, criteria == null ? Criteria.ALL : criteria),
                PageRequest.of(0, MAX_EXPORT, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent();
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Partner applications");
            CellStyle bold = wb.createCellStyle();
            Font font = wb.createFont();
            font.setBold(true);
            bold.setFont(font);
            Row h = sheet.createRow(0);
            for (int i = 0; i < EXPORT_HEADERS.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(EXPORT_HEADERS[i]);
                c.setCellStyle(bold);
            }
            sheet.createFreezePane(0, 1);
            int r = 1;
            for (PartnerApplication a : rows) {
                Row x = sheet.createRow(r++);
                int i = 0;
                text(x, i++, a.getReferenceNo());
                text(x, i++, stamp(a.getCreatedAt()));
                text(x, i++, a.getOwnerName());
                text(x, i++, a.getFirmName());
                text(x, i++, a.getMobile());
                text(x, i++, a.getWhatsapp());
                text(x, i++, a.getEmail());
                text(x, i++, a.getFranchiseType() == null ? null : franchiseLabel(a.getFranchiseType()));
                text(x, i++, a.getStatus() == null ? null : statusLabel(a.getStatus()));
                text(x, i++, a.getOfficeState());
                text(x, i++, a.getOfficeDistrict());
                text(x, i++, a.getOfficeTaluka());
                text(x, i++, a.getOfficeZone());
                text(x, i++, a.getOfficeCity());
                text(x, i++, a.getOfficeArea());
                text(x, i++, a.getOfficePincode());
                text(x, i++, a.getOfficeAddress());
                text(x, i++, a.getBusinessExperience());
                text(x, i++, yesNo(a.getLogisticsExperience()));
                text(x, i++, a.getMonthlyTurnover());
                text(x, i++, a.getAnnualIncome());
                text(x, i++, a.getGstNumber());
                text(x, i++, a.getUdyamNumber());
                text(x, i++, yesNo(a.getHasOffice()));
                number(x, i++, a.getOfficeAreaSqft());
                text(x, i++, yesNo(a.getHasVehicles()));
                number(x, i++, a.getTwoWheelers());
                number(x, i++, a.getThreeWheelers());
                number(x, i++, a.getFourWheelers());
                number(x, i++, a.getStaffCount());
                text(x, i++, a.getReason());
                text(x, i++, stamp(a.getMobileVerifiedAt()));
                text(x, i++, stamp(a.getUpdatedAt()));
                text(x, i++, a.getOwnership() == null || !a.isFranchise() ? null : a.getOwnership().label());
                text(x, i++, a.getLocationTier() == null ? null : a.getLocationTier().label());
                text(x, i++, a.getAreaType() == null ? null : a.getAreaType().label());
                text(x, i++, a.getIndustryServed());
                text(x, i++, a.getNearestAirport());
                number(x, i++, a.getAirportDistanceKm());
                text(x, i++, a.getExistingTieUps());
                number(x, i++, a.getShipmentsPerDay());
                text(x, i++, a.getKeyShippers());
                text(x, i++, a.getMapLink());
                text(x, i++, a.getLeadSource());
                text(x, i++, a.getKind().label());
                text(x, i++, a.getVehicleType() == null ? null : a.getVehicleType().label());
                text(x, i++, yesNo(a.getHasDrivingLicence()));
                text(x, i++, yesNo(a.getHasSmartphone()));
                text(x, i++, a.getWorkType() == null ? null : a.getWorkType().label());
                text(x, i++, a.getCanStart());
                text(x, i++, a.getDesignation());
                text(x, i++, a.getGoodsType());
                text(x, i++, a.getUsualWeight());
                text(x, i++, a.clientServices().stream().map(ClientService::label).collect(Collectors.joining(", ")));
                text(x, i, a.getShipsTo());
            }
            int[] widths = {16, 18, 24, 26, 14, 14, 28, 22, 16, 18, 18, 18, 14, 18, 20, 10, 40, 18, 14, 16, 16, 18, 18, 10,
                    12, 12, 12, 12, 12, 10, 50, 18, 18, 10, 24, 16, 24, 24, 14, 36, 12, 36, 36, 18,
                    18, 20, 14, 14, 12, 16, 20, 30, 16, 40, 18};
            for (int i = 0; i < EXPORT_HEADERS.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The list could not be written", e);
        }
    }

    private static void text(Row row, int col, String value) {
        row.createCell(col).setCellValue(value == null ? "" : value);
    }

    private static void number(Row row, int col, Integer value) {
        Cell c = row.createCell(col);
        if (value != null) {
            c.setCellValue(value);
        }
    }

    private static String yesNo(Boolean b) {
        return b == null ? "" : b ? "Yes" : "No";
    }

    private static String stamp(Instant t) {
        return t == null ? "" : STAMP.format(t.atZone(IST));
    }

    static String statusLabel(PartnerApplicationStatus s) {
        return switch (s) {
            case NEW -> "New";
            case CONTACTED -> "Contacted";
            case SHORTLISTED -> "Shortlisted";
            case KYC_SUBMITTED -> "KYC submitted";
            case APPROVED -> "Approved";
            case ON_HOLD -> "On hold";
            case REJECTED -> "Rejected";
        };
    }

    static String franchiseLabel(FranchiseType t) {
        return switch (t) {
            case SUPER -> "Super franchise (Hub)";
            case FRANCHISE -> "Franchise (under a Super franchise)";
            case BOOKING -> "Booking franchise (CP)";
            case DELIVERY -> "Delivery franchise (PDP)";
            case BOOKING_COUNTER -> "Booking counter";
        };
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Detail get(UUID id) {
        PartnerApplication a = load(id);
        return detail(a);
    }

    private Detail detail(PartnerApplication a) {
        Branch branch = a.getBranchId() == null ? null
                : branches.findByIdWithinCompany(a.getBranchId(), a.getCompanyId()).orElse(null);
        return new Detail(a, pincodes.findByApplication(a.getId(), a.getCompanyId()), branch);
    }

    /** Who owns the franchise, its location tier and its type, as staff settle them; fixed once its branch is created. */
    @Transactional
    @PreAuthorize(UPDATE)
    public Detail changeDetails(UUID id, FranchiseOwnership ownership, LocationTier tier, FranchiseType type) {
        PartnerApplication a = franchise(load(id));
        if (a.getBranchId() != null) {
            throw new BusinessRuleException("The branch is already created. These details can no longer change.");
        }
        if (type != a.getFranchiseType() && !type.isOffered()) {
            throw new BusinessRuleException("Choose Super, Booking or Delivery franchise.");
        }
        List<String> changes = new ArrayList<>();
        if (ownership != a.getOwnership()) {
            changes.add("Owned by " + ownership.label());
        }
        if (tier != a.getLocationTier()) {
            changes.add(tier == null ? "Location tier removed" : tier.label());
        }
        if (type != a.getFranchiseType()) {
            changes.add(franchiseLabel(type));
        }
        if (!changes.isEmpty()) {
            a.setOwnership(ownership);
            a.setLocationTier(tier);
            a.setFranchiseType(type);
            a = applications.save(a);
            record(a, PartnerApplicationHistoryAction.DETAILS_CHANGED, null, null, String.join(", ", changes));
        }
        return detail(a);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<TimelineEntry> history(UUID id) {
        PartnerApplication a = load(id);
        List<PartnerApplicationHistory> entries = history.findByApplication(a.getId(), a.getCompanyId());
        Map<UUID, String> names = new HashMap<>();
        List<UUID> ids = entries.stream().map(PartnerApplicationHistory::getChangedByUserId).filter(Objects::nonNull)
                .distinct().toList();
        for (User u : users.findAllById(ids)) {
            names.put(u.getId(), u.effectiveDisplayName());
        }
        return entries.stream().map(h -> new TimelineEntry(h,
                h.getChangedByUserId() == null ? null : names.get(h.getChangedByUserId()))).toList();
    }

    /** How many applications of {@code kind} (null: any) are in each status, every status present (zero when none). */
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Map<PartnerApplicationStatus, Long> summary(PartnerApplicationKind kind) {
        UUID companyId = requireCompany();
        Map<PartnerApplicationStatus, Long> counts = new EnumMap<>(PartnerApplicationStatus.class);
        for (PartnerApplicationStatus s : PartnerApplicationStatus.values()) {
            counts.put(s, 0L);
        }
        for (Object[] row : applications.countByStatus(companyId, kind)) {
            counts.put((PartnerApplicationStatus) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    /** How many of each kind are still NEW, every kind present. */
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Map<PartnerApplicationKind, Long> newByKind() {
        Map<PartnerApplicationKind, Long> counts = new EnumMap<>(PartnerApplicationKind.class);
        for (PartnerApplicationKind k : PartnerApplicationKind.values()) {
            counts.put(k, 0L);
        }
        for (Object[] row : applications.countNewByKind(requireCompany())) {
            counts.put((PartnerApplicationKind) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    /**
     * Moves the application to {@code status}. Putting it on hold or rejecting it needs a reason. A franchise is
     * approved by the three departments ({@link #decide}); a delivery partner or business client is approved here.
     */
    @Transactional
    @PreAuthorize(UPDATE)
    public PartnerApplication changeStatus(UUID id, PartnerApplicationStatus status, String note) {
        PartnerApplication a = load(id);
        if (a.isFranchise() && status == PartnerApplicationStatus.APPROVED && a.getStatus() != PartnerApplicationStatus.APPROVED) {
            throw new BusinessRuleException("An application is approved once Accounts, IT & Tech and Operation "
                    + "have each approved it.");
        }
        if (!a.getStatus().canMoveTo(status)) {
            throw new BusinessRuleException(a.getStatus() == PartnerApplicationStatus.APPROVED
                    ? "This application is already approved."
                    : "An application cannot move from " + label(a.getStatus()) + " to " + label(status) + ".");
        }
        String reason = trim(note);
        if ((status == PartnerApplicationStatus.REJECTED || status == PartnerApplicationStatus.ON_HOLD) && reason == null) {
            throw new BusinessRuleException("Give a reason for " + (status == PartnerApplicationStatus.REJECTED
                    ? "rejecting" : "putting on hold") + " this application.");
        }
        PartnerApplicationStatus from = a.getStatus();
        a.setStatus(status);
        PartnerApplication saved = applications.save(a);
        if (from == PartnerApplicationStatus.REJECTED) {
            // Reopened: the three departments decide afresh.
            approvals.deleteByApplication(saved.getId(), saved.getCompanyId());
        }
        record(saved, PartnerApplicationHistoryAction.STATUS_CHANGED, from, status, reason);
        return saved;
    }

    /** The three approval steps, in order, with who decided each and whether the caller can decide it now. */
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<StepView> approvals(UUID id) {
        return steps(franchise(load(id)));
    }

    /**
     * The caller's department approves or rejects its step, in order: Accounts, IT &amp; Tech, Operation. All approving
     * makes the application APPROVED; any one rejecting (with a reason) makes it REJECTED.
     */
    @Transactional
    @PreAuthorize(UPDATE)
    public List<StepView> decide(UUID id, ApprovalStep step, ApprovalDecision decision, String remarks) {
        if (step == null || decision == null) {
            throw new BusinessRuleException("Choose a step and approve or reject.");
        }
        PartnerApplication a = franchise(applications.findForUpdate(id, requireCompany())
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id)));
        if (!DECIDABLE.contains(a.getStatus())) {
            throw new BusinessRuleException(switch (a.getStatus()) {
                case APPROVED -> "This application is already approved.";
                case REJECTED -> "This application is rejected. Reopen it before approving.";
                default -> "This application is on hold. Reopen it before approving.";
            });
        }
        if (!callerSteps().contains(step)) {
            throw new BusinessRuleException("Only the " + step.label() + " department or a company admin can decide this step.");
        }
        List<PartnerApplicationApproval> made = approvals.findByApplication(a.getId(), a.getCompanyId());
        if (made.stream().anyMatch(p -> p.getStep() == step)) {
            throw new BusinessRuleException(step.label() + " has already decided this application.");
        }
        if (termsPending(a, made)) {
            throw new BusinessRuleException("Finish the Commercial terms step before the departments approve.");
        }
        ApprovalStep next = nextStep(made);
        if (step != next) {
            throw new BusinessRuleException(next.label() + " must decide before " + step.label() + ".");
        }
        String reason = trim(remarks);
        if (decision == ApprovalDecision.REJECTED && reason == null) {
            throw new BusinessRuleException("Give a reason for rejecting this application.");
        }
        UUID me = SecurityUtils.requireCurrentUser().userId();
        PartnerApplicationApproval p = new PartnerApplicationApproval();
        p.setCompanyId(a.getCompanyId());
        p.setApplicationId(a.getId());
        p.setStep(step);
        p.setDecision(decision);
        p.setRemarks(reason);
        p.setDecidedBy(me);
        p.setDecidedAt(Instant.now());
        approvals.save(p);
        made = new ArrayList<>(made);
        made.add(p);
        boolean approved = decision == ApprovalDecision.APPROVED;
        record(a, PartnerApplicationHistoryAction.APPROVAL, null, null,
                step.label() + (approved ? " approved" : " rejected") + (reason == null ? "" : ": " + reason));

        PartnerApplicationStatus from = a.getStatus();
        if (!approved) {
            a.setStatus(PartnerApplicationStatus.REJECTED);
            applications.save(a);
            record(a, PartnerApplicationHistoryAction.STATUS_CHANGED, from, PartnerApplicationStatus.REJECTED,
                    "Rejected by " + step.label() + ": " + reason);
        } else if (made.stream().filter(m -> m.getDecision() == ApprovalDecision.APPROVED).count()
                == ApprovalStep.values().length) {
            a.setStatus(PartnerApplicationStatus.APPROVED);
            applications.save(a);
            record(a, PartnerApplicationHistoryAction.STATUS_CHANGED, from, PartnerApplicationStatus.APPROVED,
                    "Approved by Accounts, IT & Tech and Operation");
        }
        return steps(a);
    }

    private boolean termsPending(PartnerApplication a, Collection<PartnerApplicationApproval> made) {
        return FranchiseOnboardingService.termsPending(a, onboarding.findByApplication(a.getId(), a.getCompanyId()), !made.isEmpty());
    }

    /** The first step nobody has decided yet; null when all have. */
    private static ApprovalStep nextStep(Collection<PartnerApplicationApproval> made) {
        Set<ApprovalStep> done = made.stream().map(PartnerApplicationApproval::getStep)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(ApprovalStep.class)));
        return Arrays.stream(ApprovalStep.values()).filter(s -> !done.contains(s)).findFirst().orElse(null);
    }

    private List<StepView> steps(PartnerApplication a) {
        Map<ApprovalStep, PartnerApplicationApproval> byStep = new EnumMap<>(ApprovalStep.class);
        for (PartnerApplicationApproval p : approvals.findByApplication(a.getId(), a.getCompanyId())) {
            byStep.put(p.getStep(), p);
        }
        Map<UUID, String> names = new HashMap<>();
        for (User u : users.findAllById(byStep.values().stream().map(PartnerApplicationApproval::getDecidedBy).distinct().toList())) {
            names.put(u.getId(), u.effectiveDisplayName());
        }
        Set<ApprovalStep> mine = DECIDABLE.contains(a.getStatus()) ? callerSteps() : EnumSet.noneOf(ApprovalStep.class);
        ApprovalStep next = termsPending(a, byStep.values()) ? null : nextStep(byStep.values());
        List<StepView> out = new ArrayList<>();
        for (ApprovalStep s : ApprovalStep.values()) {
            PartnerApplicationApproval p = byStep.get(s);
            out.add(p == null
                    ? new StepView(s, null, null, null, null, null, s == next && mine.contains(s))
                    : new StepView(s, p.getDecision(), p.getRemarks(), p.getDecidedBy(), names.get(p.getDecidedBy()),
                    p.getDecidedAt(), false));
        }
        return out;
    }

    /** A company admin decides any step; anyone else the step of their own department, if it is one of the three. */
    private Set<ApprovalStep> callerSteps() {
        AuthenticatedUser me = SecurityUtils.getCurrentUser().orElse(null);
        if (me == null) {
            return EnumSet.noneOf(ApprovalStep.class);
        }
        if (me.hasRole(Roles.COMPANY_ADMIN) || me.isPlatformTier()) {
            return EnumSet.allOf(ApprovalStep.class);
        }
        UUID companyId = requireCompany();
        User u = users.findByIdWithinCompany(me.userId(), companyId).orElse(null);
        if (u == null) {
            return EnumSet.noneOf(ApprovalStep.class);
        }
        if (u.getDepartmentId() != null) {
            var d = departments.findByIdWithinCompany(u.getDepartmentId(), companyId).orElse(null);
            if (d != null) {
                var step = ApprovalStep.forDepartment(d.getDepartmentName())
                        .or(() -> ApprovalStep.forDepartment(d.getDepartmentCode()));
                if (step.isPresent()) {
                    return EnumSet.of(step.get());
                }
            }
        }
        return ApprovalStep.forDepartment(u.getDepartment()).map(EnumSet::of).orElseGet(() -> EnumSet.noneOf(ApprovalStep.class));
    }

    @Transactional
    @PreAuthorize(UPDATE)
    public PartnerApplicationHistory addNote(UUID id, String note) {
        PartnerApplication a = load(id);
        String text = trim(note);
        if (text == null) {
            throw new BusinessRuleException("Write a note.");
        }
        return record(a, PartnerApplicationHistoryAction.NOTE, null, null, text);
    }

    private PartnerApplicationHistory record(PartnerApplication a, PartnerApplicationHistoryAction action,
                                             PartnerApplicationStatus from, PartnerApplicationStatus to, String note) {
        PartnerApplicationHistory h = new PartnerApplicationHistory();
        h.setCompanyId(a.getCompanyId());
        h.setApplicationId(a.getId());
        h.setAction(action);
        h.setFromStatus(from);
        h.setToStatus(to);
        h.setNote(note);
        h.setChangedByUserId(SecurityUtils.getCurrentUserId().orElse(null));
        return history.save(h);
    }

    private PartnerApplication load(UUID id) {
        UUID companyId = requireCompany();
        return applications.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    /** Refuses a delivery partner's or business client's application where only a franchise has the thing asked for. */
    static PartnerApplication franchise(PartnerApplication a) {
        if (!a.isFranchise()) {
            throw new BusinessRuleException("This is a " + a.getKind().label().toLowerCase()
                    + " application. Only franchise applications have this.");
        }
        return a;
    }

    private static Specification<PartnerApplication> matching(UUID companyId, Criteria c) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(root.get("companyId"), companyId));
            if (c.status() != null) {
                where.add(cb.equal(root.get("status"), c.status()));
            }
            if (c.kind() != null) {
                where.add(cb.equal(root.get("kind"), c.kind()));
            }
            if (c.franchiseType() != null) {
                where.add(cb.equal(root.get("franchiseType"), c.franchiseType()));
            }
            if (c.ownership() != null) {
                where.add(cb.equal(root.get("ownership"), c.ownership()));
            }
            if (c.locationTier() != null) {
                where.add(cb.equal(root.get("locationTier"), c.locationTier()));
            }
            if (c.from() != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("createdAt"), c.from()));
            }
            if (c.to() != null) {
                where.add(cb.lessThan(root.get("createdAt"), c.to()));
            }
            String q = trim(c.q());
            if (q != null) {
                String like = "%" + q.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                where.add(cb.or(
                        cb.like(cb.lower(root.get("referenceNo")), like),
                        cb.like(cb.lower(root.get("ownerName")), like),
                        cb.like(cb.lower(root.get("firmName")), like),
                        cb.like(root.get("mobile"), like),
                        cb.like(root.get("officePincode"), like),
                        cb.like(cb.lower(root.get("officeDistrict")), like)));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }

    static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Partner applications belong to a company."));
    }

    private static String trim(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        return t.length() > 1000 ? t.substring(0, 1000) : t;
    }

    private static String label(PartnerApplicationStatus s) {
        return s.name().replace('_', ' ').toLowerCase();
    }
}
