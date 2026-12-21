package com.courier.modules.finance.application;

import com.courier.modules.finance.application.event.CashHandoverEvent;
import com.courier.modules.finance.domain.CashHandover;
import com.courier.modules.finance.domain.CashHandoverMode;
import com.courier.modules.finance.domain.ExpenseCategory;
import com.courier.modules.finance.domain.CashHandoverKind;
import com.courier.modules.finance.domain.CashHandoverRepository;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class CashHandoverServiceImpl implements CashHandoverService {

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** Longest window one list or report call may cover. */
    static final int MAX_DAYS = 93;
    private static final String ENTITY = "CashHandover";
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000");
    private static final Set<String> PROOF_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "heic");
    private static final int MAX_PROOF_BYTES = 10 * 1024 * 1024;

    private final CashHandoverRepository repository;
    private final FinanceBranchScope scope;
    private final AuditService auditService;
    private final FileStoragePort fileStorage;
    private final ApplicationEventPublisher events;
    private final WalletService wallets;
    private final com.courier.modules.finance.domain.ShipmentPaymentPort shipmentPayments;
    private final Clock clock;

    @Autowired
    public CashHandoverServiceImpl(CashHandoverRepository repository, FinanceBranchScope scope, AuditService auditService,
                                   FileStoragePort fileStorage, ApplicationEventPublisher events, WalletService wallets,
                                   com.courier.modules.finance.domain.ShipmentPaymentPort shipmentPayments) {
        this(repository, scope, auditService, fileStorage, events, wallets, shipmentPayments, Clock.systemUTC());
    }

    CashHandoverServiceImpl(CashHandoverRepository repository, FinanceBranchScope scope, AuditService auditService,
                            FileStoragePort fileStorage, ApplicationEventPublisher events, WalletService wallets,
                            com.courier.modules.finance.domain.ShipmentPaymentPort shipmentPayments, Clock clock) {
        this.repository = repository;
        this.scope = scope;
        this.auditService = auditService;
        this.fileStorage = fileStorage;
        this.events = events;
        this.wallets = wallets;
        this.shipmentPayments = shipmentPayments;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ the holder

    @Override
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public String uploadProof(UploadProofCommand command) {
        UUID companyId = scope.requireCompany();
        if (command.content() == null || command.content().length == 0) {
            throw new BusinessRuleException("Choose an image of the proof.");
        }
        if (command.content().length > MAX_PROOF_BYTES) {
            throw new BusinessRuleException("The image is too large; keep it under 10 MB.");
        }
        String extension = extensionOf(command.filename());
        if (!PROOF_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG / PNG / WEBP / HEIC images are accepted as handover proof.");
        }
        String key = "%s/cash-handover-%s.%s".formatted(companyId, UUID.randomUUID(), extension);
        return fileStorage.upload(new FileStoragePort.UploadRequest(command.content(), key, command.contentType(),
                "cash-handover-proof")).url();
    }

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover submit(SubmitCommand command) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branchId = scope.resolveBranch(command.branchId(), companyId, caller);

        BigDecimal amount = command.amount();
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("The amount must be more than zero.");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessRuleException("Enter a valid amount in rupees and paise.");
        }
        boolean expense = command.kind() == CashHandoverKind.EXPENSE;
        // An expense is cash spent from the cash in hand: its mode is always CASH.
        CashHandoverMode mode = expense ? CashHandoverMode.CASH : command.mode();
        if (mode == null) {
            throw new BusinessRuleException("Choose how the cash is handed over.");
        }
        if (expense && command.category() == null) {
            throw new BusinessRuleException("Choose what the money was spent on.");
        }
        if (expense && command.category() == ExpenseCategory.OTHER && trimToNull(command.remarks(), 500) == null) {
            throw new BusinessRuleException("Write what the money was spent on.");
        }
        UUID toUserId = command.toUserId();
        if (toUserId != null) {
            if (expense) {
                throw new BusinessRuleException("An expense is not handed to anyone; leave the receiver out.");
            }
            if (toUserId.equals(caller.userId())) {
                throw new BusinessRuleException("Choose someone else to hand the cash to.");
            }
            if (scope.handoverRecipients(companyId, branchId).stream().noneMatch(u -> u.userId().equals(toUserId))) {
                throw new BusinessRuleException("Hand the cash to a branch manager, a company admin or an accounts user.");
            }
        }
        String shipmentNumber = normalizeShipment(command.shipmentNumber());
        if (shipmentNumber != null) {
            if (expense) {
                throw new BusinessRuleException("An expense is not for a shipment; leave the shipment number out.");
            }
            com.courier.modules.finance.domain.ShipmentPaymentPort.Due due = requireDue(companyId, branchId, shipmentNumber);
            shipmentNumber = due.shipmentNumber();
            if (amount.compareTo(due.amount()) < 0) {
                throw new BusinessRuleException("Shipment %s needs ₹%s; the amount is less than that."
                        .formatted(shipmentNumber, due.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()));
            }
        }
        String proof = trimToNull(command.proofImageUrl(), 500);
        if (proof != null && !(proof.startsWith("https://") || proof.startsWith("http://"))) {
            throw new BusinessRuleException("Upload the image again.");
        }
        // Cash handed to a colleague needs no proof image: they confirm it themselves.
        if (proof == null && !expense && toUserId == null) {
            throw new BusinessRuleException("Upload a proof image (deposit slip, UPI screenshot or photo of the cash).");
        }
        LocalDate today = LocalDate.now(clock.withZone(IST));
        LocalDate day = command.handoverDate() == null ? today : command.handoverDate();
        if (day.isAfter(today)) {
            throw new BusinessRuleException(expense ? "The expense date cannot be in the future." : "The handover date cannot be in the future.");
        }

        CashHandover built = CashHandover.builder()
                .branchId(branchId)
                .userId(caller.userId())
                .toUserId(toUserId)
                .amount(amount.setScale(Wallet.MONEY_SCALE))
                .kind(expense ? CashHandoverKind.EXPENSE : CashHandoverKind.HANDOVER)
                .expenseCategory(expense ? command.category() : null)
                .mode(mode)
                .reference(trimToNull(command.reference(), 100))
                .shipmentNumber(shipmentNumber)
                .remarks(trimToNull(command.remarks(), 500))
                .handoverDate(day)
                .proofImageUrl(proof)
                .submittedAt(now())
                .build();
        // Petrol / fuel and tea & refreshments are approved on the spot (owner, 2026-12-09).
        boolean autoApproved = expense && command.category().autoApproved();
        if (autoApproved) {
            built.approve(caller.userId(), now(), "Auto-approved: " + command.category().label());
        }
        CashHandover saved = repository.save(built);

        log.info("Cash handover {} submitted: {} by user {} at branch {}", saved.getId(), amount.toPlainString(),
                caller.userId(), branchId);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("branchId", branchId.toString());
        details.put("amount", amount.toPlainString());
        details.put("mode", mode.name());
        details.put("kind", expense ? "EXPENSE" : "HANDOVER");
        if (expense) details.put("category", command.category().name());
        if (toUserId != null) details.put("toUserId", toUserId.toString());
        if (shipmentNumber != null) details.put("shipmentNumber", shipmentNumber);
        details.put("handoverDate", day.toString());
        auditService.record(AuditAction.CASH_HANDOVER_SUBMITTED, ENTITY, saved.getId(), details);
        if (autoApproved) {
            audit(AuditAction.CASH_HANDOVER_APPROVED, saved, saved.getDecisionRemarks());
        }
        publish(saved, caller.userId(), autoApproved ? saved.getDecisionRemarks() : null);
        return saved;
    }

    // ------------------------------------------------------------------------------------------------ the receiver

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover approve(UUID handoverId, String note) {
        AuthenticatedUser caller = scope.caller();
        CashHandover handover = decidable(handoverId, caller);
        handover.approve(caller.userId(), now(), trimToNull(note, 500));
        CashHandover saved = repository.save(handover);
        // No wallet effect (owner, 2026-12-08): an approved handover or expense only settles outstanding cash.
        // V236: a handover for a shipment turns that shipment's pending payment PAID.
        if (saved.getShipmentNumber() != null) {
            shipmentPayments.settle(scope.requireCompany(), saved.getShipmentNumber(), saved.getId(), saved.getAmount());
        }
        audit(AuditAction.CASH_HANDOVER_APPROVED, saved, saved.getDecisionRemarks());
        publish(saved, caller.userId(), saved.getDecisionRemarks());
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover reject(UUID handoverId, String reason) {
        AuthenticatedUser caller = scope.caller();
        CashHandover handover = decidable(handoverId, caller);
        handover.reject(caller.userId(), now(), trimToNull(reason, 500));
        CashHandover saved = repository.save(handover);
        audit(AuditAction.CASH_HANDOVER_REJECTED, saved, saved.getDecisionRemarks());
        publish(saved, caller.userId(), saved.getDecisionRemarks());
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover voidHandover(UUID handoverId, String reason) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        CashHandover handover = inScope(handoverId, companyId, caller);
        if (!handover.isApproved()) {
            throw new BusinessRuleException("Only an approved handover can be voided; a pending one is rejected instead.");
        }
        boolean admin = caller.hasRole(Roles.COMPANY_ADMIN);
        if (!admin && !caller.userId().equals(handover.getDecidedBy())) {
            throw new AccessDeniedException("Only whoever approved this handover, or a company admin, can void it.");
        }
        handover.voidWith(caller.userId(), now(), trimToNull(reason, 500));
        CashHandover saved = repository.save(handover);
        // Undo a wallet credit an approval posted between 2026-12-04 and 2026-12-08 (a no-op for any other).
        wallets.reverseCashHandoverCredit(saved.getId(), walletRemarks(saved, "voided", saved.getVoidReason()));
        if (saved.getShipmentNumber() != null) {
            shipmentPayments.unsettle(companyId, saved.getShipmentNumber(), saved.getId());
        }
        audit(AuditAction.CASH_HANDOVER_VOIDED, saved, saved.getVoidReason());
        publish(saved, caller.userId(), saved.getVoidReason());
        return saved;
    }

    // ------------------------------------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<CashHandover> list(UUID branchId, LocalDate from, LocalDate to, UUID userId) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branch = scope.resolveBranch(branchId, companyId, caller);
        LocalDate[] range = range(from, to, clock);
        UUID onlyUser = scope.seesTeam(caller) ? userId : caller.userId();
        return repository.findForBranchBetween(companyId, branch, range[0], range[1]).stream()
                .filter(h -> onlyUser == null || onlyUser.equals(h.getUserId()) || onlyUser.equals(h.getToUserId()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<CashHandover> pending(UUID branchId) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branch = scope.resolveBranch(branchId, companyId, caller);
        boolean team = scope.seesTeam(caller);
        return repository.findPendingForBranch(companyId, branch).stream()
                .filter(h -> team || caller.userId().equals(h.getUserId()) || caller.userId().equals(h.getToUserId()))
                .toList();
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public CashHandover recordUpiBooking(UpiBookingCommand command) {
        UUID companyId = scope.requireCompany();
        requireUpiReceiver(command.adminUserId());
        if (command.bookingUserId() == null) {
            throw new BusinessRuleException("A QR/UPI booking needs the user who booked it.");
        }
        CashHandover saved = repository.save(CashHandover.builder()
                .branchId(command.branchId())
                .userId(command.bookingUserId())
                .toUserId(command.adminUserId())
                .kind(CashHandoverKind.UPI_BOOKING)
                .mode(CashHandoverMode.UPI)
                .amount(command.amount().setScale(Wallet.MONEY_SCALE, java.math.RoundingMode.HALF_UP))
                .reference(trimToNull(command.shipmentNumber(), 100))
                .shipmentNumber(trimToNull(command.shipmentNumber(), 40))
                .remarks(trimToNull("QR/UPI payment for shipment " + command.shipmentNumber() + " received by "
                        + scope.displayName(command.adminUserId(), companyId), 500))
                .handoverDate(LocalDate.now(clock.withZone(IST)))
                .submittedAt(now())
                .build());
        log.info("QR/UPI booking {} raised handover {} ({}) from user {} to admin {}", command.shipmentNumber(),
                saved.getId(), saved.getAmount().toPlainString(), command.bookingUserId(), command.adminUserId());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("branchId", command.branchId().toString());
        details.put("amount", saved.getAmount().toPlainString());
        details.put("kind", "UPI_BOOKING");
        details.put("shipmentNumber", command.shipmentNumber());
        details.put("toUserId", command.adminUserId().toString());
        auditService.record(AuditAction.CASH_HANDOVER_SUBMITTED, ENTITY, saved.getId(), details);
        publish(saved, command.bookingUserId(), null);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover give(GiveCommand command) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        if (!caller.hasRole(Roles.COMPANY_ADMIN)) {
            throw new AccessDeniedException("Only a company admin records money sent to a user.");
        }
        UUID branchId = scope.resolveBranch(command.branchId(), companyId, caller);
        BigDecimal amount = command.amount();
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("The amount must be more than zero.");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessRuleException("Enter a valid amount in rupees and paise.");
        }
        UUID userId = command.userId();
        if (userId == null) {
            throw new BusinessRuleException("Choose the user you sent the money to.");
        }
        if (userId.equals(caller.userId())) {
            throw new BusinessRuleException("Choose someone else: this records money sent to another user.");
        }
        if (scope.activeUsersOfBranch(companyId, branchId).stream().noneMatch(u -> u.userId().equals(userId))) {
            throw new BusinessRuleException("Choose an active user of this branch.");
        }
        String proof = trimToNull(command.proofImageUrl(), 500);
        if (proof != null && !(proof.startsWith("https://") || proof.startsWith("http://"))) {
            throw new BusinessRuleException("Upload the image again.");
        }
        LocalDate today = LocalDate.now(clock.withZone(IST));
        LocalDate day = command.givenOn() == null ? today : command.givenOn();
        if (day.isAfter(today)) {
            throw new BusinessRuleException("The date cannot be in the future.");
        }
        com.courier.modules.finance.domain.UpiApp app = command.app() == null
                ? com.courier.modules.finance.domain.UpiApp.OTHER_UPI : command.app();
        String note = trimToNull(command.remarks(), 450);
        String remarks = "Sent by " + app.label() + (note == null ? "" : " · " + note);

        CashHandover built = CashHandover.builder()
                .branchId(branchId)
                .userId(caller.userId())
                .toUserId(userId)
                .kind(CashHandoverKind.CASH_GIVEN)
                .mode(CashHandoverMode.UPI)
                .amount(amount.setScale(Wallet.MONEY_SCALE))
                .reference(trimToNull(command.reference(), 100))
                .remarks(remarks)
                .handoverDate(day)
                .proofImageUrl(proof)
                .submittedAt(now())
                .build();
        // The admin is the one who sent it, so there is nobody else to confirm it.
        built.approve(caller.userId(), now(), null);
        CashHandover saved = repository.save(built);

        log.info("Cash given {}: {} by admin {} to user {} at branch {}", saved.getId(), amount.toPlainString(),
                caller.userId(), userId, branchId);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("branchId", branchId.toString());
        details.put("amount", amount.toPlainString());
        details.put("kind", "CASH_GIVEN");
        details.put("app", app.name());
        details.put("toUserId", userId.toString());
        details.put("handoverDate", day.toString());
        auditService.record(AuditAction.CASH_HANDOVER_SUBMITTED, ENTITY, saved.getId(), details);
        audit(AuditAction.CASH_HANDOVER_APPROVED, saved, null);
        publish(saved, caller.userId(), null);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public CashHandover take(TakeCommand command) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        if (!caller.hasRole(Roles.COMPANY_ADMIN)) {
            throw new AccessDeniedException("Only a company admin debits a user's petty cash.");
        }
        UUID branchId = scope.resolveBranch(command.branchId(), companyId, caller);
        BigDecimal amount = command.amount();
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("The amount must be more than zero.");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessRuleException("Enter a valid amount in rupees and paise.");
        }
        UUID userId = command.userId();
        if (userId == null) {
            throw new BusinessRuleException("Choose the user to debit.");
        }
        if (userId.equals(caller.userId())) {
            throw new BusinessRuleException("Choose someone else: you cannot debit your own petty cash.");
        }
        if (scope.activeUsersOfBranch(companyId, branchId).stream().noneMatch(u -> u.userId().equals(userId))) {
            throw new BusinessRuleException("Choose an active user of this branch.");
        }
        String reason = trimToNull(command.reason(), 450);
        if (reason == null) {
            throw new BusinessRuleException("Give a reason for the debit.");
        }
        LocalDate today = LocalDate.now(clock.withZone(IST));
        LocalDate day = command.takenOn() == null ? today : command.takenOn();
        if (day.isAfter(today)) {
            throw new BusinessRuleException("The date cannot be in the future.");
        }

        CashHandover built = CashHandover.builder()
                .branchId(branchId)
                .userId(caller.userId())
                .toUserId(userId)
                .kind(CashHandoverKind.CASH_TAKEN)
                .mode(CashHandoverMode.CASH)
                .amount(amount.setScale(Wallet.MONEY_SCALE))
                .remarks(reason)
                .handoverDate(day)
                .submittedAt(now())
                .build();
        // The admin is the one correcting it, so there is nobody else to confirm it.
        built.approve(caller.userId(), now(), null);
        CashHandover saved = repository.save(built);

        log.info("Petty cash debit {}: {} by admin {} from user {} at branch {}", saved.getId(), amount.toPlainString(),
                caller.userId(), userId, branchId);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("branchId", branchId.toString());
        details.put("amount", amount.toPlainString());
        details.put("kind", "CASH_TAKEN");
        details.put("toUserId", userId.toString());
        details.put("handoverDate", day.toString());
        details.put("reason", reason);
        auditService.record(AuditAction.CASH_HANDOVER_SUBMITTED, ENTITY, saved.getId(), details);
        audit(AuditAction.CASH_HANDOVER_APPROVED, saved, null);
        publish(saved, caller.userId(), reason);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<com.courier.modules.finance.domain.BranchDirectoryPort.UserRef> giveTargets(UUID branchId) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        if (!caller.hasRole(Roles.COMPANY_ADMIN)) {
            throw new AccessDeniedException("Only a company admin records money sent to a user.");
        }
        UUID branch = scope.resolveBranch(branchId, companyId, caller);
        return scope.activeUsersOfBranch(companyId, branch).stream()
                .filter(u -> !u.userId().equals(caller.userId()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<com.courier.modules.finance.domain.BranchDirectoryPort.UserRef> upiReceivers() {
        return scope.activeCompanyAdmins(scope.requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    public void requireUpiReceiver(UUID userId) {
        if (userId == null || scope.activeCompanyAdmins(scope.requireCompany()).stream().noneMatch(u -> u.userId().equals(userId))) {
            throw new BusinessRuleException("Choose the company admin whose QR/UPI the customer paid into.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public List<Recipient> recipients(UUID branchId) {
        UUID companyId = scope.requireCompany();
        AuthenticatedUser caller = scope.caller();
        UUID branch = scope.resolveBranch(branchId, companyId, caller);
        java.util.Set<UUID> managers = scope.branchManagerIds(companyId, branch);
        return scope.handoverRecipients(companyId, branch).stream()
                .filter(u -> !u.userId().equals(caller.userId()))
                .map(u -> new Recipient(u, managers.contains(u.userId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(FinanceBranchScope.COMPANY_USERS_ONLY)
    public com.courier.modules.finance.domain.ShipmentPaymentPort.Due shipmentDue(UUID branchId, String shipmentNumber) {
        UUID companyId = scope.requireCompany();
        UUID branch = scope.resolveBranch(branchId, companyId, scope.caller());
        String number = normalizeShipment(shipmentNumber);
        if (number == null) {
            throw new BusinessRuleException("Enter the shipment number.");
        }
        return requireDue(companyId, branch, number);
    }

    // ------------------------------------------------------------------------------------------------ internals

    /** The branch's shipment with a pending payment that no other waiting handover already names. */
    private com.courier.modules.finance.domain.ShipmentPaymentPort.Due requireDue(UUID companyId, UUID branchId, String number) {
        com.courier.modules.finance.domain.ShipmentPaymentPort.Due due = shipmentPayments.find(companyId, number)
                .orElseThrow(() -> new BusinessRuleException(
                        "Shipment %s has no counter payment to settle (only a Paid booking whose payment is pending).".formatted(number)));
        if (!branchId.equals(due.branchId())) {
            throw new BusinessRuleException("Shipment %s was booked at another branch.".formatted(number));
        }
        if (due.cancelled()) {
            throw new BusinessRuleException("Shipment %s is cancelled.".formatted(number));
        }
        if (!due.pending()) {
            throw new BusinessRuleException("Shipment %s is already paid.".formatted(number));
        }
        if (repository.existsPendingForShipment(companyId, due.shipmentNumber())) {
            throw new BusinessRuleException("A handover for shipment %s is already waiting for approval.".formatted(number));
        }
        return due;
    }

    private static String normalizeShipment(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (s.length() > 40) throw new BusinessRuleException("Enter a valid shipment number.");
        return s;
    }


    /** A pending handover the caller may approve or reject: a receiver role, in their branch, and not their own. */
    private CashHandover decidable(UUID handoverId, AuthenticatedUser caller) {
        UUID companyId = scope.requireCompany();
        // Handed to a colleague (V234): only that colleague approves or rejects it.
        CashHandover toColleague = repository.findByIdWithinCompany(handoverId, companyId)
                .filter(h -> h.getToUserId() != null).orElse(null);
        if (toColleague != null) {
            if (!caller.userId().equals(toColleague.getToUserId())) {
                throw new AccessDeniedException("Only the user this cash was handed to can approve or reject it.");
            }
            if (toColleague.getKind() == CashHandoverKind.UPI_BOOKING && !caller.hasRole(Roles.COMPANY_ADMIN)) {
                throw new AccessDeniedException("Only a company admin approves a QR/UPI booking payment.");
            }
            return toColleague;
        }
        if (!scope.canApproveHandover(caller)) {
            throw new AccessDeniedException("Only a branch manager, the accounts desk or a company admin approves cash handovers.");
        }
        CashHandover handover = inScope(handoverId, companyId, caller);
        // An expense is approved by a company admin or the accounts desk (owner, 2026-12-01), not a branch manager.
        if (handover.isExpense() && !scope.canApproveExpense(caller)) {
            throw new AccessDeniedException("Only a company admin or the accounts desk approves expenses.");
        }
        if (handover.getUserId().equals(caller.userId())) {
            throw new BusinessRuleException("You cannot approve or reject your own handover; someone else must receive your cash.");
        }
        return handover;
    }

    /** The handover, if the caller's branch scope reaches it (404 otherwise, like every other read). */
    private CashHandover inScope(UUID handoverId, UUID companyId, AuthenticatedUser caller) {
        CashHandover handover = repository.findByIdWithinCompany(handoverId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, handoverId));
        scope.resolveBranch(handover.getBranchId(), companyId, caller);
        return handover;
    }

    /** Notifications go out after commit — see {@link CashHandoverEvent}. */
    private void publish(CashHandover h, UUID actor, String note) {
        events.publishEvent(new CashHandoverEvent(scope.requireCompany(), h.getId(), h.getBranchId(), h.getUserId(), actor,
                h.getStatus(), h.getAmount(), h.getMode(), h.getHandoverDate(), note,
                h.isExpense() && h.getExpenseCategory() != null ? h.getExpenseCategory().label() : null, h.getToUserId(),
                h.isCashGiven(), h.isCashTaken()));
    }

    /** "Cash handover (bank deposit) from Ravi approved" / "Expense (Petrol) by Ravi voided: wrong amount". */
    private String walletRemarks(CashHandover h, String what, String reason) {
        String who = scope.displayName(h.getUserId(), h.getCompanyId());
        String head = h.isExpense()
                ? "Expense" + (h.getExpenseCategory() == null ? "" : " (" + h.getExpenseCategory().label() + ")") + " by " + who
                : "Cash handover (" + h.getMode().name().replace('_', ' ').toLowerCase() + ") from " + who;
        String text = head + " " + what + (reason == null ? "" : ": " + reason);
        return text.length() > 500 ? text.substring(0, 500) : text;
    }

    private void audit(AuditAction action, CashHandover h, String note) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("userId", h.getUserId().toString());
        details.put("amount", h.getAmount().toPlainString());
        details.put("status", h.getStatus().name());
        if (note != null) details.put("note", note);
        auditService.record(action, ENTITY, h.getId(), details);
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    /** Validates a report window: both ends default to today (IST), {@code to} not before {@code from}, at most
     *  {@link #MAX_DAYS} days. */
    static LocalDate[] range(LocalDate from, LocalDate to, Clock clock) {
        LocalDate today = LocalDate.now(clock.withZone(IST));
        LocalDate f = from == null ? (to == null ? today : to) : from;
        LocalDate t = to == null ? (from == null ? today : f) : to;
        if (t.isBefore(f)) {
            throw new BusinessRuleException("The end date cannot be before the start date.");
        }
        if (ChronoUnit.DAYS.between(f, t) >= MAX_DAYS) {
            throw new BusinessRuleException("Choose at most " + MAX_DAYS + " days at a time.");
        }
        return new LocalDate[]{f, t};
    }

    private static String extensionOf(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        return dot < 0 || dot == filename.length() - 1 ? "" : filename.substring(dot + 1).toLowerCase();
    }

    private static String trimToNull(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        if (v.length() > max) {
            throw new BusinessRuleException("Keep it to " + max + " characters.");
        }
        return v;
    }
}
