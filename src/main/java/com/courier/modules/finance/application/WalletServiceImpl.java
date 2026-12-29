package com.courier.modules.finance.application;

import static com.courier.shared.security.SecurityUtils.denyDeliveryPerson;
import com.courier.modules.finance.application.command.CustomerRechargeOrderCommand;
import com.courier.modules.finance.application.command.CustomerBookingDebitCommand;
import com.courier.modules.finance.application.command.CustomerBookingRefundCommand;
import com.courier.modules.finance.application.command.CustomerCreditCommand;
import com.courier.modules.finance.application.command.CustomerDebitCommand;
import com.courier.modules.finance.application.command.BookingDebitCommand;
import com.courier.modules.finance.application.command.CodDeliveryDebitCommand;
import com.courier.modules.finance.application.command.CommissionCreditCommand;
import com.courier.modules.finance.application.command.CreditCommand;
import com.courier.modules.finance.application.command.DebitCommand;
import com.courier.modules.finance.application.command.DeliveryWeightCommissionCreditCommand;
import com.courier.modules.finance.application.command.DrsChargeCreditCommand;
import com.courier.modules.finance.application.command.RechargeCommand;
import com.courier.modules.finance.application.command.ShipmentReversalCommand;
import com.courier.modules.finance.application.event.WalletEvent;
import com.courier.modules.finance.application.payment.PaymentGatewayPort;
import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.finance.domain.PaymentStatus;
import com.courier.modules.finance.domain.RechargeMode;
import com.courier.modules.finance.domain.RechargeOrder;
import com.courier.modules.finance.domain.RechargeOrderRepository;
import com.courier.modules.finance.domain.PendingCommissionPort;
import com.courier.modules.finance.domain.ReferenceType;
import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.finance.domain.TransactionType;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.finance.domain.WalletNumberGenerator;
import com.courier.modules.finance.domain.WalletPeriodTotal;
import com.courier.modules.finance.domain.WalletRepository;
import com.courier.modules.finance.domain.WalletTransaction;
import com.courier.modules.finance.domain.WalletTransactionCriteria;
import com.courier.modules.finance.domain.WalletTransactionRepository;
import com.courier.modules.finance.domain.WalletTransactionSpecifications;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Branch wallet use cases.
 *
 * <p>Three things hold this module together, and none of them is negotiable.
 *
 * <ol>
 *   <li><b>Balance and ledger move together or not at all.</b> Every mutation goes through
 *       {@link #post}, which writes the {@link WalletTransaction} and applies the balance
 *       inside one transaction. There is no other path, and no method here sets a balance.</li>
 *   <li><b>The wallet row is locked, not versioned.</b> Money paths load through
 *       {@code lockByBranchIdWithinCompany} ({@code SELECT ... FOR UPDATE}). Two concurrent
 *       bookings against one branch serialise; with optimistic locking one would lose and a
 *       customer would see a failed payment for a race they had no part in.</li>
 *   <li><b>The amount credited comes from the gateway, never from the client.</b> See
 *       {@link #completeRecharge}.</li>
 * </ol>
 *
 * <p>Per-method {@code @PreAuthorize} gates the role tier; the finer "your branch" is
 * enforced in code, because it depends on the caller's own placement. Reads out of scope
 * answer 404 (don't reveal another branch exists); writes out of scope answer 403 (the
 * caller reached a branch of their own company they simply may not act on) — the same split
 * {@code BranchServiceImpl} makes.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {

    private static final String ENTITY = "Wallet";
    private static final String LEDGER_ENTITY = "WalletTransaction";

    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String AUTHENTICATED = "isAuthenticated()";

    /** A customer acting on their own wallet, through the customer portal. The portal passes the
     *  customer it authenticated; this gate is the second lock, so a staff token can never reach
     *  these entry points even if one were wired to a controller by mistake. */
    private static final String CUSTOMER_ONLY = "hasRole('" + Roles.CUSTOMER + "')";

    /**
     * Whose wallet a money path is acting on: a branch's or a customer's, never both. The branch
     * paths build {@link #branch}; the customer paths build {@link #customer}. Everything after
     * the wallet is located — the row lock, {@link #post}, the audit and the events — is shared.
     */
    private record Owner(UUID branchId, UUID customerId) {

        static Owner branch(UUID branchId) {
            return new Owner(branchId, null);
        }

        static Owner customer(UUID customerId) {
            return new Owner(null, customerId);
        }

        static Owner of(Wallet wallet) {
            return wallet.getCustomerId() != null ? customer(wallet.getCustomerId()) : branch(wallet.getBranchId());
        }

        static Owner of(RechargeOrder order) {
            return order.getCustomerId() != null ? customer(order.getCustomerId()) : branch(order.getBranchId());
        }

        boolean isCustomer() {
            return customerId != null;
        }

        UUID id() {
            return isCustomer() ? customerId : branchId;
        }
    }

    /** Company-wide financial reach — restricted to the two roles the Finance Report's
     *  nav entry itself is gated on, not every company user with wallet read access. */
    private static final String FINANCE_READERS = "hasAnyRole('" + Roles.COMPANY_ADMIN
            + "', '" + com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER + "')";

    /**
     * Moving a company's money is a company's own act.
     *
     * <p>A platform operator is excluded explicitly rather than by accident. They have no
     * branch, so {@code resolveBranchForWrite} would refuse them anyway — but "it happens
     * not to work" is not the same as "it is not allowed", and the day someone gives a
     * super admin a branch for testing, the accident stops protecting anything. A
     * recharge that a platform operator made is indistinguishable in the ledger from one
     * the branch made, which is precisely what a ledger exists to prevent.
     */
    private static final String COMPANY_USERS_ONLY =
            "isAuthenticated() and !hasRole('" + Roles.SUPER_ADMIN + "') "
                    + "and !hasRole('" + Roles.PLATFORM_ADMIN + "')";

    /** Wallet numbers are random; a collision is improbable, not impossible. */
    private static final int NUMBER_ATTEMPTS = 5;

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final BranchDirectoryPort branchDirectory;
    private final PendingCommissionPort pendingCommission;
    private final CompanyPaymentGatewayResolver paymentGatewayResolver;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final RechargeOrderTracker rechargeOrders;
    private final RechargeOrderRepository rechargeOrderRepository;
    private final CustomerWalletService customerWallets;
    private final WalletAutoCredit autoCredit;

    // ------------------------------------------------------------- provisioning

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public Wallet getOrCreateForBranch(UUID branchId) {
        UUID companyId = requireCompany();
        requireBranchExists(branchId, companyId);

        Optional<Wallet> existing = walletRepository.findByBranchIdWithinCompany(branchId, companyId);
        if (existing.isPresent()) {
            return existing.get();
        }

        Wallet wallet = Wallet.builder()
                .walletNumber(nextWalletNumber())
                .branchId(branchId)
                .status(com.courier.modules.finance.domain.WalletStatus.ACTIVE)
                .availableBalance(Wallet.ZERO)
                .holdBalance(Wallet.ZERO)
                .currency(Wallet.DEFAULT_CURRENCY)
                .build();

        // A concurrent first access could race us here. uk_wallets_company_branch is the
        // arbiter: the loser gets a DataIntegrityViolationException, which the global
        // handler renders as a 409, and the retry finds the wallet the winner created.
        // Rare by construction — this happens at most once in a branch's lifetime.
        Wallet saved = walletRepository.save(wallet);

        log.info("Wallet {} created for branch {} in company {}",
                saved.getWalletNumber(), branchId, companyId);
        auditService.record(AuditAction.WALLET_CREATED, ENTITY, saved.getId(),
                Map.of("walletNumber", saved.getWalletNumber(), "branchId", branchId.toString()));
        eventPublisher.publishEvent(new WalletEvent.WalletCreated(
                saved.getId(), companyId, branchId, saved.getWalletNumber(), Instant.now()));

        return saved;
    }

    // -------------------------------------------------------------------- reads

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public Wallet getForBranch(UUID branchId) {
        UUID companyId = requireCompany();
        UUID resolved = resolveBranchForRead(branchId, companyId);
        // Not read-only: a branch created before this module exists without a wallet, and
        // "your wallet does not exist" is not an answer a branch user can act on.
        return getOrCreateForBranch(resolved);
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletSummary summarise(UUID branchId) {
        denyDeliveryPerson();
        UUID companyId = requireCompany();
        UUID resolved = resolveBranchForRead(branchId, companyId);
        Wallet wallet = getOrCreateForBranch(resolved);
        return summaries(List.of(wallet), branchDirectory.findBranch(resolved, companyId).stream().toList(), companyId).get(0);
    }

    @Override
    @Transactional
    @PreAuthorize(FINANCE_READERS)
    public List<WalletSummary> companySummary() {
        denyDeliveryPerson();
        UUID companyId = requireCompany();
        List<BranchDirectoryPort.BranchRef> branches = branchDirectory.listBranches(companyId);
        if (branches.isEmpty()) {
            return List.of();
        }
        Map<UUID, Wallet> existing = walletRepository.findAllByBranchIdInWithinCompany(
                        branches.stream().map(BranchDirectoryPort.BranchRef::branchId).toList(), companyId).stream()
                .collect(Collectors.toMap(Wallet::getBranchId, w -> w));
        List<Wallet> wallets = branches.stream()
                .map(b -> existing.containsKey(b.branchId()) ? existing.get(b.branchId()) : getOrCreateForBranch(b.branchId()))
                .toList();
        return summaries(wallets, branches, companyId);
    }

    /** Shared by {@link #summarise} and {@link #companySummary}: the summaries of these branch wallets, in the same order.
     *  Every figure is one query for all the wallets, so the number of branches does not add queries. */
    private List<WalletSummary> summaries(List<Wallet> wallets, List<BranchDirectoryPort.BranchRef> branches, UUID companyId) {
        Instant startOfDay = LocalDate.now(ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant startOfMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant();
        List<UUID> walletIds = wallets.stream().map(Wallet::getId).toList();

        Map<UUID, BranchDirectoryPort.BranchRef> refs = branches.stream()
                .collect(Collectors.toMap(BranchDirectoryPort.BranchRef::branchId, b -> b));
        Totals today = new Totals(transactionRepository.totalsSince(walletIds, companyId, startOfDay));
        Totals month = new Totals(transactionRepository.totalsSince(walletIds, companyId, startOfMonth));
        Totals all = new Totals(transactionRepository.totalsSince(walletIds, companyId, Instant.EPOCH));
        Totals commission = new Totals(transactionRepository.totalsSinceForSubTypes(
                walletIds, companyId, COMMISSION_REASONS, startOfDay));
        Map<UUID, WalletTransaction> recharges = transactionRepository
                .findLatestOfType(walletIds, companyId, SubTransactionType.WRC).stream()
                .collect(Collectors.toMap(WalletTransaction::getWalletId, t -> t, (first, second) -> first));
        Map<UUID, PendingCommissionPort.PendingCommission> pendings = pendingCommission.pendingCommissionFor(
                wallets.stream().map(Wallet::getBranchId).toList(), companyId);

        return wallets.stream().map(wallet -> {
            UUID id = wallet.getId();
            BranchDirectoryPort.BranchRef branch = refs.get(wallet.getBranchId());
            WalletTransaction lastRecharge = recharges.get(id);
            PendingCommissionPort.PendingCommission pending = pendings.getOrDefault(
                    wallet.getBranchId(), PendingCommissionPort.PendingCommission.ZERO);
            return new WalletSummary(
                    wallet,
                    branch == null ? null : branch.branchCode(),
                    branch == null ? null : branch.branchName(),
                    today.amount(id, TransactionType.CR),
                    today.amount(id, TransactionType.DR),
                    month.amount(id, TransactionType.CR),
                    month.amount(id, TransactionType.DR),
                    all.amount(id, TransactionType.CR),
                    all.amount(id, TransactionType.DR),
                    commission.amount(id, TransactionType.CR),
                    pending.bookingPending(),
                    pending.deliveryPending(),
                    all.entries(id),
                    all.lastAt(id),
                    lastRecharge == null ? null : lastRecharge.getAmount(),
                    lastRecharge == null ? null : lastRecharge.getCreatedAt());
        }).toList();
    }

    /** The rows of one {@code totalsSince} query, read per wallet; nothing recorded is zero. */
    private record Totals(List<WalletPeriodTotal> rows) {

        private java.util.stream.Stream<WalletPeriodTotal> of(UUID walletId) {
            return rows.stream().filter(r -> r.walletId().equals(walletId));
        }

        BigDecimal amount(UUID walletId, TransactionType type) {
            return Wallet.normalise(of(walletId).filter(r -> r.type() == type)
                    .map(WalletPeriodTotal::amount).findFirst().orElse(null));
        }

        long entries(UUID walletId) {
            return of(walletId).mapToLong(WalletPeriodTotal::entries).sum();
        }

        Instant lastAt(UUID walletId) {
            return of(walletId).map(WalletPeriodTotal::lastAt).max(java.util.Comparator.naturalOrder()).orElse(null);
        }
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public Page<WalletTransaction> searchTransactions(UUID branchId,
                                                      WalletTransactionCriteria criteria,
                                                      Pageable pageable) {
        denyDeliveryPerson();
        UUID companyId = requireCompany();
        UUID resolved = resolveBranchForRead(branchId, companyId);
        Wallet wallet = getOrCreateForBranch(resolved);

        // The wallet and company are pinned here, never taken from the request: a criteria
        // object that arrived with someone else's wallet id would be someone else's statement.
        WalletTransactionCriteria safe =
                (criteria == null ? WalletTransactionCriteria.none() : criteria)
                        .scopedTo(wallet.getId(), companyId);

        return transactionRepository.findAll(WalletTransactionSpecifications.matching(safe), pageable);
    }

    private static boolean isNotEmpty(java.util.Set<?> values) {
        return values != null && !values.isEmpty();
    }

    // ------------------------------------------------------- recharge attempts

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_USERS_ONLY)
    public Page<RechargeOrder> searchRechargeAttempts(UUID branchId, PaymentStatus status, RechargeMode mode,
                                                      java.time.LocalDate fromDate, java.time.LocalDate toDate,
                                                      String search, Pageable pageable) {
        denyDeliveryPerson();
        UUID companyId = requireCompany();
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        boolean companyWide = isAdmin(caller) || caller.hasRole(
                com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER);
        UUID scopedBranch = companyWide ? branchId
                : ownBranch(caller, companyId).orElseThrow(() -> new BusinessRuleException(
                        "You are not assigned to a branch, so there is no wallet to report on."));
        if (companyWide && scopedBranch != null) {
            requireBranchExists(scopedBranch, companyId);
        }
        Instant from = fromDate == null ? null : fromDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = toDate == null ? null : toDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        String like = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";

        return rechargeOrderRepository.findAll((root, query, cb) -> {
            java.util.List<jakarta.persistence.criteria.Predicate> p = new java.util.ArrayList<>();
            p.add(cb.equal(root.get("companyId"), companyId));
            if (scopedBranch != null) p.add(cb.equal(root.get("branchId"), scopedBranch));
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (mode != null) p.add(cb.equal(root.get("mode"), mode));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) p.add(cb.lessThan(root.get("createdAt"), to));
            if (like != null) {
                p.add(cb.or(cb.like(cb.lower(root.get("transactionNo")), like),
                        cb.like(cb.lower(root.get("gatewayOrderId")), like),
                        cb.like(cb.lower(root.get("gatewayPaymentId")), like)));
            }
            return cb.and(p.toArray(jakarta.persistence.criteria.Predicate[]::new));
        }, pageable);
    }

    // ----------------------------------------------------------------- recharge

    @Override
    @Transactional
    @PreAuthorize(COMPANY_USERS_ONLY)
    public PaymentGatewayPort.GatewayOrder openRecharge(RechargeCommand command) {
        UUID companyId = requireCompany();
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        UUID branchId = resolveBranchForWrite(command.branchId(), companyId);
        Wallet wallet = getOrCreateForBranch(branchId);
        requireOperational(wallet);

        return startRecharge(companyId, paymentGateway, wallet, Owner.branch(branchId), command.amount());
    }

    @Override
    @Transactional
    @PreAuthorize(CUSTOMER_ONLY)
    public PaymentGatewayPort.GatewayOrder openRechargeForCustomer(CustomerRechargeOrderCommand command) {
        UUID companyId = requireCompany();
        UUID customerId = command.customerId();
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        Wallet wallet = customerWallets.provisionForCustomer(companyId, customerId);
        requireOperational(wallet);

        return startRecharge(companyId, paymentGateway, wallet, Owner.customer(customerId), command.amount());
    }

    /** Steps shared by a branch's and a customer's recharge once the wallet is known. */
    private PaymentGatewayPort.GatewayOrder startRecharge(UUID companyId, PaymentGatewayPort paymentGateway,
                                                          Wallet wallet, Owner owner, BigDecimal requested) {
        BigDecimal amount = requirePositiveAmount(requested);

        // Our own record first, with our own transaction number — committed before the
        // gateway is called, so an attempt is never lost to a gateway timeout or a crash,
        // and the number is the gateway receipt. It is a recharge-order row, deliberately not
        // a ledger entry: a ledger entry is a record of money that moved (see V102).
        String transactionNo = WalletNumberGenerator.transactionNumber();
        RechargeOrder attempt = owner.isCustomer()
                ? rechargeOrders.beginForCustomer(companyId, wallet.getId(), owner.customerId(), amount,
                        wallet.getCurrency(), paymentGateway.name(), transactionNo)
                : rechargeOrders.begin(companyId, wallet.getId(), owner.branchId(), amount,
                        wallet.getCurrency(), paymentGateway.name(), transactionNo);

        // The gateway echoes these notes back on the webhook; the webhook finds the wallet from them.
        Map<String, String> notes = new HashMap<>();
        notes.put("walletNumber", wallet.getWalletNumber());
        notes.put(owner.isCustomer() ? "customerId" : "branchId", owner.id().toString());
        notes.put("companyId", companyId.toString());
        notes.put("transactionNo", transactionNo);

        PaymentGatewayPort.GatewayOrder order;
        try {
            order = paymentGateway.createOrder(amount, wallet.getCurrency(), transactionNo, notes);
        } catch (RuntimeException e) {
            rechargeOrders.markFailed(attempt.getId(), "Gateway order was not created: " + e.getMessage());
            throw e;
        }
        rechargeOrders.attachGatewayOrder(attempt.getId(), order.orderId());

        log.info("Recharge {} (order {}) opened for wallet {} ({} {}) by {}",
                transactionNo, order.orderId(), wallet.getWalletNumber(), wallet.getCurrency(),
                amount.toPlainString(), currentActor());
        auditService.record(AuditAction.WALLET_RECHARGE_INITIATED, ENTITY, wallet.getId(),
                Map.of("walletNumber", wallet.getWalletNumber(),
                        "amount", amount.toPlainString(),
                        "gateway", order.gateway(),
                        "transactionNo", transactionNo,
                        "gatewayOrderId", order.orderId()));

        return order;
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_USERS_ONLY)
    public WalletTransaction completeRecharge(RechargeCommand command) {
        UUID companyId = requireCompany();
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        UUID branchId = resolveBranchForWrite(command.branchId(), companyId);

        return completeFor(companyId, paymentGateway, Owner.branch(branchId), command.paymentReference(),
                command.gatewayOrderId(), command.signature(), command.remarks());
    }

    @Override
    @Transactional
    @PreAuthorize(CUSTOMER_ONLY)
    public WalletTransaction completeRechargeForCustomer(UUID customerId, String gatewayOrderId,
                                                         String paymentReference, String signature) {
        UUID companyId = requireCompany();
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        return completeFor(companyId, paymentGateway, Owner.customer(customerId), paymentReference,
                gatewayOrderId, signature, null);
    }

    /** Step two of a recharge, once the owner is known. The credited amount comes from the gateway. */
    private WalletTransaction completeFor(UUID companyId, PaymentGatewayPort paymentGateway, Owner owner,
                                          String paymentReference, String gatewayOrderId, String signatureValue,
                                          String remarks) {
        String paymentId = required(paymentReference, "paymentReference");
        String orderId = required(gatewayOrderId, "gatewayOrderId");
        String signature = required(signatureValue, "signature");

        // Idempotency, before anything else. A client that retries, a double-submitted
        // form and a webhook that fires twice must all credit the wallet exactly once.
        Optional<WalletTransaction> already =
                transactionRepository.findByPaymentReferenceWithinCompany(paymentId, companyId);
        if (already.isPresent()) {
            log.info("Recharge {} already recorded as {}; returning it unchanged",
                    paymentId, already.get().getTransactionNo());
            rechargeOrders.markSuccess(companyId, orderId, paymentId, already.get().getId());
            return already.get();
        }
        // Not ours, but recorded by someone. Refuse flatly rather than saying whose it is.
        if (transactionRepository.isPaymentReferenceRecorded(paymentId)) {
            log.warn("Payment {} was presented by company {} but is already recorded elsewhere",
                    paymentId, companyId);
            throw new BusinessRuleException("This payment has already been recorded.");
        }

        // 1. The confirmation really came from the gateway.
        paymentGateway.verifyPayment(
                new PaymentGatewayPort.PaymentConfirmation(orderId, paymentId, signature));

        // 2. What was actually paid, according to the gateway — not according to the
        //    client — and post it. Shared with the webhook path below, whose own
        //    authenticity check (the whole-payload webhook signature) happens before this
        //    is ever called, not via a per-payment HMAC.
        return settlePayment(companyId, owner, paymentGateway, orderId, paymentId,
                remarks, currentActor());
    }

    /**
     * Settles a recharge from a Razorpay webhook — the case {@link #completeRecharge} exists
     * to cover but cannot reach on its own: a browser tab closed after the gateway captured
     * the payment but before the confirmation call landed. The money is real and sitting at
     * the gateway either way; without this it is never credited until someone notices and
     * credits it by hand.
     *
     * <p>No {@code @PreAuthorize} — a gateway webhook carries no authenticated user, so the
     * ordinary per-method role gate has nothing to check. Safety instead comes from the
     * caller: {@code RazorpayWebhookController} verifies the whole-payload webhook signature
     * (a secret this method never sees) before calling this, and binds {@code companyId}
     * via {@link com.courier.shared.company.CompanyContext#runAs} from the order's own
     * {@code notes} — the same notes {@link #openRecharge} wrote, not anything the webhook
     * body claims about itself. This method must never be reachable from a normal
     * authenticated request.
     *
     * <p>Idempotent exactly like {@link #completeRecharge}: if the browser already settled
     * this payment, {@code settlePayment}'s lookup returns that entry unchanged.
     */
    @Override
    @Transactional
    public WalletTransaction settleFromWebhook(UUID companyId, UUID branchId,
                                               String gatewayOrderId, String paymentId) {
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        return settlePayment(companyId, Owner.branch(branchId), paymentGateway, gatewayOrderId, paymentId,
                "Settled via gateway webhook — browser did not confirm", "webhook");
    }

    /** {@link #settleFromWebhook} for a customer's recharge. Same rules, same caller restrictions. */
    @Override
    @Transactional
    public WalletTransaction settleFromWebhookForCustomer(UUID companyId, UUID customerId,
                                                          String gatewayOrderId, String paymentId) {
        PaymentGatewayPort paymentGateway = paymentGatewayResolver.resolve(companyId);
        return settlePayment(companyId, Owner.customer(customerId), paymentGateway, gatewayOrderId, paymentId,
                "Settled via gateway webhook — browser did not confirm", "webhook");
    }

    /**
     * What was actually paid, according to the gateway — not according to any client — then
     * posted to the ledger. Idempotent on {@code paymentId}: a retry, a double submit and a
     * webhook that fires after (or before) the browser confirmation all credit the wallet
     * exactly once, whichever caller gets there first.
     */
    private WalletTransaction settlePayment(UUID companyId, Owner owner,
                                            PaymentGatewayPort paymentGateway,
                                            String orderId, String paymentId,
                                            String remarks, String actor) {
        Optional<WalletTransaction> already =
                transactionRepository.findByPaymentReferenceWithinCompany(paymentId, companyId);
        if (already.isPresent()) {
            log.info("Recharge {} already recorded as {}; returning it unchanged",
                    paymentId, already.get().getTransactionNo());
            rechargeOrders.markSuccess(companyId, orderId, paymentId, already.get().getId());
            return already.get();
        }
        // Not ours, but recorded by someone. Refuse flatly rather than saying whose it is.
        if (transactionRepository.isPaymentReferenceRecorded(paymentId)) {
            log.warn("Payment {} was presented by company {} but is already recorded elsewhere",
                    paymentId, companyId);
            throw new BusinessRuleException("This payment has already been recorded.");
        }

        PaymentGatewayPort.GatewayPayment payment = paymentGateway.fetchPayment(paymentId);
        if (!payment.captured()) {
            throw new BusinessRuleException(
                    "The payment has not been captured by the gateway and cannot be credited.");
        }
        if (!orderId.equals(payment.orderId())) {
            log.warn("Payment {} belongs to order {}, not the presented {}",
                    paymentId, payment.orderId(), orderId);
            throw new BusinessRuleException("The payment does not belong to that order.");
        }

        Wallet wallet = lockOwned(owner, companyId);
        requireOperational(wallet);
        if (payment.currency() != null && !payment.currency().equalsIgnoreCase(wallet.getCurrency())) {
            throw new BusinessRuleException(
                    "The payment was made in %s but the wallet holds %s."
                            .formatted(payment.currency(), wallet.getCurrency()));
        }

        WalletTransaction entry = post(wallet, companyId, TransactionType.CR,
                SubTransactionType.WRC, payment.amount(),
                ReferenceType.PAYMENT, orderId, remarks,
                payment.gateway(), paymentId);
        rechargeOrders.markSuccess(companyId, orderId, paymentId, entry.getId());

        log.info("Wallet {} recharged {} {} via {} ({}) by {}",
                wallet.getWalletNumber(), wallet.getCurrency(),
                payment.amount().toPlainString(), payment.gateway(), paymentId, actor);
        auditService.record(AuditAction.WALLET_RECHARGED, ENTITY, wallet.getId(),
                Map.of("walletNumber", wallet.getWalletNumber(),
                        "transactionNo", entry.getTransactionNo(),
                        "amount", payment.amount().toPlainString(),
                        "gateway", payment.gateway(),
                        "paymentReference", paymentId,
                        "balanceAfter", entry.getBalanceAfter().toPlainString()));
        eventPublisher.publishEvent(new WalletEvent.WalletRecharged(
                wallet.getId(), companyId, owner.branchId(), entry.getId(), payment.gateway(), paymentId,
                payment.amount(), entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_USERS_ONLY)
    public RechargeOrder checkRechargeAttempt(UUID rechargeOrderId) {
        UUID companyId = requireCompany();
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        RechargeOrder order = rechargeOrderRepository.findById(rechargeOrderId)
                .filter(o -> companyId.equals(o.getCompanyId()))
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, rechargeOrderId));
        boolean companyWide = isAdmin(caller) || caller.hasRole(
                com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER);
        // A customer's recharge has no branch: only company-wide staff may check it.
        if (!companyWide && (order.getBranchId() == null
                || !ownBranch(caller, companyId).filter(order.getBranchId()::equals).isPresent())) {
            throw new ResourceNotFoundException(ENTITY, rechargeOrderId);
        }
        reconcileRecharge(order.getId());
        return rechargeOrderRepository.findById(order.getId()).orElse(order);
    }

    @Override
    @Transactional
    public void markRechargeFailed(UUID companyId, String gatewayOrderId, String reason) {
        rechargeOrders.markFailedByGatewayOrder(companyId, gatewayOrderId, reason);
    }

    /** A PENDING recharge older than this with no captured payment is given up on (a late
     *  capture is still settled by the webhook). */
    private static final java.time.Duration RECHARGE_PAYMENT_WINDOW = java.time.Duration.ofMinutes(10);
    /** An attempt that never got a gateway order id (crash between the two steps). */
    private static final java.time.Duration RECHARGE_ORDER_CREATE_WINDOW = java.time.Duration.ofMinutes(10);

    @Override
    @Transactional
    public void reconcileRecharge(UUID rechargeOrderId) {
        RechargeOrder order = rechargeOrderRepository.findById(rechargeOrderId).orElse(null);
        if (order == null || !order.isPending()) {
            return;
        }
        UUID companyId = order.getCompanyId();
        Instant now = Instant.now();
        java.time.Duration age = java.time.Duration.between(order.getCreatedAt(), now);

        if (order.getGatewayOrderId() == null) {
            if (age.compareTo(RECHARGE_ORDER_CREATE_WINDOW) > 0) {
                rechargeOrders.markFailed(order.getId(), "The gateway order was never created.");
            }
            return;
        }

        PaymentGatewayPort gateway = paymentGatewayResolver.resolve(companyId);
        List<PaymentGatewayPort.OrderPayment> payments;
        try {
            payments = gateway.fetchOrderPayments(order.getGatewayOrderId());
        } catch (BusinessRuleException unreachable) {
            // Transient (gateway down) or misconfigured: leave PENDING, try again next run.
            log.warn("Recharge {} could not be checked at the gateway: {}",
                    order.getTransactionNo(), unreachable.getMessage());
            rechargeOrders.touch(order.getId());
            return;
        }

        Optional<PaymentGatewayPort.OrderPayment> captured =
                payments.stream().filter(PaymentGatewayPort.OrderPayment::captured).findFirst();
        if (captured.isPresent()) {
            settlePayment(companyId, Owner.of(order), gateway, order.getGatewayOrderId(),
                    captured.get().paymentId(), "Settled by reconciliation — no confirmation reached us",
                    "scheduler");
            return;
        }
        if (!payments.isEmpty() && payments.stream().allMatch(p -> "failed".equalsIgnoreCase(p.status()))) {
            String reason = payments.get(payments.size() - 1).error();
            rechargeOrders.markFailed(order.getId(), reason == null ? "The payment failed at the gateway." : reason);
            return;
        }
        if (age.compareTo(RECHARGE_PAYMENT_WINDOW) > 0) {
            rechargeOrders.markFailed(order.getId(), "No payment was captured within 10 minutes.");
            return;
        }
        rechargeOrders.touch(order.getId());
    }

    // ------------------------------------------------------------ manual credit

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public WalletTransaction credit(CreditCommand command) {
        UUID companyId = requireCompany();
        UUID branchId = resolveBranchForWrite(command.branchId(), companyId);

        return creditOwned(companyId, Owner.branch(branchId), command.amount(), command.subTransactionType(),
                command.referenceType(), command.referenceId(), command.remarks());
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public WalletTransaction creditForCustomer(CustomerCreditCommand command) {
        UUID companyId = requireCompany();
        UUID customerId = command.customerId();
        // 404 for a customer of another company, and opens the wallet of one that predates wallets.
        customerWallets.getForCustomer(customerId);

        return creditOwned(companyId, Owner.customer(customerId), command.amount(), command.subTransactionType(),
                command.referenceType(), command.referenceId(), command.remarks());
    }

    @Override
    @Transactional
    public WalletTransaction creditCodForCustomer(com.courier.modules.finance.application.command.CustomerCodCreditCommand command) {
        UUID companyId = requireCompany();
        BigDecimal amount = requirePositiveAmount(command.amount());
        String ref = command.shipmentId().toString();
        // Runs as whoever delivered the parcel (a branch user, a delivery boy): the staff-only getForCustomer would refuse them.
        customerWallets.provisionForCustomer(companyId, command.customerId());
        // Locked first so two deliveries of one shipment serialise and the second sees the first's credit.
        Wallet wallet = lockOwned(Owner.customer(command.customerId()), companyId);
        Optional<WalletTransaction> already = transactionRepository
                .findSettledByReferenceWithinCompany(ReferenceType.SHIPMENT, ref, companyId).stream()
                .filter(t -> t.getSubTransactionType() == SubTransactionType.COD && t.getTransactionType() == TransactionType.CR
                        && wallet.getId().equals(t.getWalletId()))
                .findFirst();
        if (already.isPresent()) {
            return already.get();
        }
        return creditOwned(companyId, Owner.customer(command.customerId()), amount, SubTransactionType.COD, ReferenceType.SHIPMENT, ref,
                "COD collected for shipment " + command.shipmentNumber());
    }

    @Override
    @Transactional
    public WalletTransaction debitRtoForCustomer(com.courier.modules.finance.application.command.CustomerRtoChargeCommand command) {
        UUID companyId = requireCompany();
        BigDecimal amount = requirePositiveAmount(command.amount());
        String ref = command.bookingId().toString();
        // Runs as the customer viewing the booking, branch staff, or the background tracking job: not the staff-only getForCustomer.
        customerWallets.provisionForCustomer(companyId, command.customerId());
        // Locked first so two return signals for one booking serialise and the second sees the first's debit.
        Wallet wallet = lockOwned(Owner.customer(command.customerId()), companyId);
        Optional<WalletTransaction> already = transactionRepository
                .findSettledByReferenceWithinCompany(ReferenceType.PORTAL_BOOKING, ref, companyId).stream()
                .filter(t -> t.getSubTransactionType() == SubTransactionType.RTO && wallet.getId().equals(t.getWalletId()))
                .findFirst();
        if (already.isPresent()) {
            return already.get();
        }
        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, SubTransactionType.RTO, amount,
                ReferenceType.PORTAL_BOOKING, ref, "Return to sender charge for " + command.reference(), null, null);
        log.info("Wallet {} debited {} {} RTO charge for portal booking {}", wallet.getWalletNumber(), wallet.getCurrency(),
                amount.toPlainString(), ref);
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(wallet.getId(), companyId, null, entry.getId(),
                SubTransactionType.RTO, amount, entry.getBalanceAfter(), Instant.now()));
        return entry;
    }

    @Override
    @Transactional
    public WalletTransaction debitInstallationForCustomer(
            com.courier.modules.finance.application.command.CustomerInstallationChargeCommand command) {
        UUID companyId = requireCompany();
        BigDecimal amount = requirePositiveAmount(command.amount());
        String ref = command.bookingId().toString();
        customerWallets.provisionForCustomer(companyId, command.customerId());
        // Locked first so a repeated signal for one booking serialises and sees the first debit.
        Wallet wallet = lockOwned(Owner.customer(command.customerId()), companyId);
        Optional<WalletTransaction> already = transactionRepository
                .findSettledByReferenceWithinCompany(ReferenceType.PORTAL_BOOKING, ref, companyId).stream()
                .filter(t -> t.getSubTransactionType() == SubTransactionType.INS && wallet.getId().equals(t.getWalletId()))
                .findFirst();
        if (already.isPresent()) {
            return already.get();
        }
        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, SubTransactionType.INS, amount,
                ReferenceType.PORTAL_BOOKING, ref, "Installation charge for " + command.reference(), null, null);
        log.info("Wallet {} debited {} {} installation charge for portal booking {}", wallet.getWalletNumber(), wallet.getCurrency(),
                amount.toPlainString(), ref);
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(wallet.getId(), companyId, null, entry.getId(),
                SubTransactionType.INS, amount, entry.getBalanceAfter(), Instant.now()));
        return entry;
    }

    // ------------------------------------------------------ customer wallets (money out)

    @Override
    @Transactional
    @PreAuthorize(CUSTOMER_ONLY)
    public WalletTransaction debitForCustomerBooking(CustomerBookingDebitCommand command) {
        UUID companyId = requireCompany();
        BigDecimal amount = requirePositiveAmount(command.amount());
        String bookingRef = command.bookingId().toString();
        SubTransactionType reason = SubTransactionType.SBK;
        reason.requireSupports(TransactionType.DR);

        // The row lock is taken first so two callers for one booking serialise, and the second sees the first's entry.
        Wallet wallet = lockOwned(Owner.customer(command.customerId()), companyId);
        requireOperational(wallet);
        Optional<WalletTransaction> already = transactionRepository
                .findSettledByReferenceWithinCompany(ReferenceType.PORTAL_BOOKING, bookingRef, companyId).stream()
                .filter(t -> t.getSubTransactionType() == reason)
                .findFirst();
        if (already.isPresent()) {
            return already.get();
        }

        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, amount,
                ReferenceType.PORTAL_BOOKING, bookingRef, command.remarks(), null, null);

        log.info("Wallet {} debited {} {} for portal booking {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), amount.toPlainString(), bookingRef, currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, null, entry.getId(), reason, amount,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    @Override
    @Transactional
    public List<WalletTransaction> refundCustomerBooking(CustomerBookingRefundCommand command) {
        UUID companyId = requireCompany();
        List<WalletTransaction> originals = new java.util.ArrayList<>(
                transactionRepository.findSettledByReferenceWithinCompany(
                        ReferenceType.PORTAL_BOOKING, command.bookingId().toString(), companyId));
        java.util.Set<UUID> alreadyRefunded = reversedEntryIds(originals);
        List<WalletTransaction> refunds = new java.util.ArrayList<>();
        for (WalletTransaction original : originals) {
            if (original.getSubTransactionType() == SubTransactionType.SBK
                    && !alreadyRefunded.contains(original.getId())) {
                refunds.add(postReversal(original, companyId, command.remarks()));
            }
        }
        return refunds;
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public WalletTransaction debitForCustomer(CustomerDebitCommand command) {
        UUID companyId = requireCompany();
        // 404 for a customer of another company, and opens the wallet of one that predates wallets.
        customerWallets.getForCustomer(command.customerId());

        BigDecimal amount = requirePositiveAmount(command.amount());
        SubTransactionType reason = command.subTransactionType() == null
                ? SubTransactionType.MDB : command.subTransactionType();
        reason.requireSupports(TransactionType.DR);

        Wallet wallet = lockOwned(Owner.customer(command.customerId()), companyId);
        requireOperational(wallet);

        // Wallet.applyDebit refuses an overdraft; the ledger entry is only written if it succeeds.
        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, amount,
                command.referenceType() == null ? ReferenceType.MANUAL : command.referenceType(),
                command.referenceId(), command.remarks(), null, null);

        log.info("Wallet {} debited {} {} ({}) by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), amount.toPlainString(), reason, currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, null, entry.getId(), reason, amount,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    /** A manual credit once the owner is known. Shared by a branch's and a customer's wallet. */
    private WalletTransaction creditOwned(UUID companyId, Owner owner, BigDecimal requested,
                                          SubTransactionType requestedReason, ReferenceType referenceType,
                                          String referenceId, String remarks) {
        BigDecimal amount = requirePositiveAmount(requested);
        SubTransactionType reason = requestedReason == null ? SubTransactionType.MCR : requestedReason;
        reason.requireSupports(TransactionType.CR);

        Wallet wallet = lockOwned(owner, companyId);
        requireOperational(wallet);

        // A manual recharge is recorded in the recharge table first (born SUCCESS), then the
        // ledger entry is written — same order as an online one. Other manual credit reasons
        // (commission, adjustment...) are not recharges and touch only the ledger.
        RechargeOrder manualRecharge = null;
        if (reason == SubTransactionType.MCR) {
            manualRecharge = owner.isCustomer()
                    ? rechargeOrders.recordManualForCustomer(companyId, wallet.getId(), owner.customerId(), amount,
                            wallet.getCurrency(), nextTransactionNumber(), remarks)
                    : rechargeOrders.recordManual(companyId, wallet.getId(), owner.branchId(), amount,
                            wallet.getCurrency(), nextTransactionNumber(), remarks);
        }

        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, reason, amount,
                referenceType == null ? ReferenceType.MANUAL : referenceType,
                referenceId, remarks, null, null);
        if (manualRecharge != null) {
            rechargeOrders.linkLedger(manualRecharge.getId(), entry.getId());
        }

        log.info("Wallet {} credited {} {} ({}) by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), amount.toPlainString(), reason, currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, owner.branchId(), entry.getId(), reason, amount,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------------------- manual debit

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public WalletTransaction debit(DebitCommand command) {
        UUID companyId = requireCompany();
        UUID branchId = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal amount = requirePositiveAmount(command.amount());
        SubTransactionType reason = command.subTransactionType() == null
                ? SubTransactionType.MDB : command.subTransactionType();
        reason.requireSupports(TransactionType.DR);

        Wallet wallet = lockOrThrow(branchId, companyId);
        requireOperational(wallet);

        // Wallet.applyDebit refuses an overdraft; the ledger entry is only written if it
        // succeeds, so a rejected debit leaves no trace of a balance that never changed.
        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, amount,
                command.referenceType() == null ? ReferenceType.MANUAL : command.referenceType(),
                command.referenceId(), command.remarks(), null, null);

        log.info("Wallet {} debited {} {} ({}) by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), amount.toPlainString(), reason, currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, branchId, entry.getId(), reason, amount,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------------------- COD delivery debit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction debitForCodDelivery(CodDeliveryDebitCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.COD;
        reason.requireSupports(TransactionType.DR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} debited {} {} for COD delivery {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), command.shipmentNumber(),
                currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------------------- TO_PAY receipt debit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction debitForToPayReceivedAtBranch(CodDeliveryDebitCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.TPY;
        reason.requireSupports(TransactionType.DR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} debited {} {} for TO_PAY receipt {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), command.shipmentNumber(),
                currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------- To-Pay paid online at delivery

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction creditForOnlineToPay(CodDeliveryDebitCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);
        // Lock first, then read the ledger: two runs for the same shipment cannot both see "no OPY yet".
        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        List<WalletTransaction> ledger = transactionRepository.findSettledByReferenceWithinCompany(
                ReferenceType.SHIPMENT, command.shipmentNumber(), companyId);
        if (ledger.stream().anyMatch(t -> t.getSubTransactionType() == SubTransactionType.OPY)) {
            log.info("Online To-Pay credit-back for shipment {} already posted", command.shipmentNumber());
            return null;
        }
        java.util.Set<UUID> reversed = reversedEntryIds(ledger);
        WalletTransaction receipt = ledger.stream()
                .filter(t -> t.getSubTransactionType() == SubTransactionType.TPY && !t.getTransactionType().isCredit()
                        && java.util.Objects.equals(t.getWalletId(), wallet.getId()) && !reversed.contains(t.getId()))
                .findFirst().orElse(null);
        if (receipt == null) {
            log.info("Shipment {} paid online at delivery: no standing TO_PAY receipt debit on wallet {}, nothing to "
                    + "credit back", command.shipmentNumber(), wallet.getWalletNumber());
            return null;
        }
        requireOperational(wallet);
        SubTransactionType reason = SubTransactionType.OPY;
        BigDecimal amount = receipt.getAmount();
        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, reason, amount,
                ReferenceType.SHIPMENT, command.shipmentNumber(),
                "Paid online at delivery for shipment " + command.shipmentNumber() + " — reversing "
                        + receipt.getTransactionNo(), null, null);

        log.info("Wallet {} credited {} {} for shipment {} paid online at delivery by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), amount.toPlainString(), command.shipmentNumber(), currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, amount,
                entry.getBalanceAfter(), Instant.now()));
        return entry;
    }

    // ------------------------------------------------------------- DRS charge credit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction creditForDrsCharge(DrsChargeCreditCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.DRS;
        reason.requireSupports(TransactionType.CR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} credited {} {} DRS commission for shipment {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), command.shipmentNumber(),
                currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // --------------------------------------------------- cash handover credit / void

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction creditForCashHandover(com.courier.modules.finance.application.command.CashHandoverCreditCommand command) {
        UUID branchId = command.branchId(), handoverId = command.handoverId();
        BigDecimal amount = command.amount();
        String remarks = command.remarks();
        UUID companyId = requireCompany();
        requireBranchExists(branchId, companyId);
        BigDecimal validated = requirePositiveAmount(amount);
        List<WalletTransaction> ledger = transactionRepository.findSettledByReferenceWithinCompany(
                ReferenceType.CASH_HANDOVER, handoverId.toString(), companyId);
        if (net(ledger).signum() > 0) {
            return ledger.stream().filter(t -> t.getTransactionType().isCredit()).reduce((a, b) -> b).orElseThrow();
        }

        Wallet wallet = lockOrThrow(branchId, companyId);
        requireOperational(wallet);
        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, SubTransactionType.BST, validated,
                ReferenceType.CASH_HANDOVER, handoverId.toString(), remarks, null, null);

        log.info("Wallet {} credited {} {} for cash handover {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), handoverId, currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, branchId, entry.getId(), SubTransactionType.BST, validated,
                entry.getBalanceAfter(), Instant.now()));
        return entry;
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction reverseCashHandoverCredit(UUID handoverId, String remarks) {
        UUID companyId = requireCompany();
        List<WalletTransaction> ledger = transactionRepository.findSettledByReferenceWithinCompany(
                ReferenceType.CASH_HANDOVER, handoverId.toString(), companyId);
        BigDecimal open = net(ledger);
        if (open.signum() <= 0) {
            return null;
        }
        UUID walletId = ledger.stream().filter(t -> t.getTransactionType().isCredit()).reduce((a, b) -> b)
                .orElseThrow().getWalletId();
        Wallet source = walletRepository.findByIdWithinCompany(walletId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, walletId));
        Wallet wallet = lockOwned(Owner.of(source), companyId);
        requireOperational(wallet);
        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, SubTransactionType.BST, open,
                ReferenceType.CASH_HANDOVER, handoverId.toString(), remarks, null, null);

        log.info("Wallet {} debited {} {} undoing voided cash handover {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), open.toPlainString(), handoverId, currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, wallet.getBranchId(), entry.getId(), SubTransactionType.BST, open,
                entry.getBalanceAfter(), Instant.now()));
        return entry;
    }

    /** Credits minus debits on one reference's ledger. */
    private static BigDecimal net(List<WalletTransaction> ledger) {
        BigDecimal net = BigDecimal.ZERO;
        for (WalletTransaction t : ledger) {
            net = t.getTransactionType().isCredit() ? net.add(t.getAmount()) : net.subtract(t.getAmount());
        }
        return net;
    }

    // --------------------------------------------------- delivery weight commission credit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction creditForDeliveryWeightCommission(DeliveryWeightCommissionCreditCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.DWC;
        reason.requireSupports(TransactionType.CR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} credited {} {} delivery weight commission for shipment {} by {}",
                wallet.getWalletNumber(), wallet.getCurrency(), validated.toPlainString(),
                command.shipmentNumber(), currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // -------------------------------------------------------------- booking debit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction debitForBooking(BookingDebitCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.SBK;
        reason.requireSupports(TransactionType.DR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.DR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} debited {} {} for booking {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), command.shipmentNumber(),
                currentActor());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ---------------------------------------------------------- commission credit

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public WalletTransaction creditCommission(CommissionCreditCommand command) {
        UUID companyId = requireCompany();
        UUID resolvedBranch = resolveBranchForWrite(command.branchId(), companyId);

        BigDecimal validated = requirePositiveAmount(command.amount());
        SubTransactionType reason = SubTransactionType.COM;
        reason.requireSupports(TransactionType.CR);

        Wallet wallet = lockOrThrow(resolvedBranch, companyId);
        requireOperational(wallet);

        WalletTransaction entry = post(wallet, companyId, TransactionType.CR, reason, validated,
                ReferenceType.SHIPMENT, command.shipmentNumber(), command.remarks(), null, null);

        log.info("Wallet {} credited {} {} commission for booking {} by {}", wallet.getWalletNumber(),
                wallet.getCurrency(), validated.toPlainString(), command.shipmentNumber(),
                currentActor());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(),
                ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(
                wallet.getId(), companyId, resolvedBranch, entry.getId(), reason, validated,
                entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------------------ shipment cancellation

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public List<WalletTransaction> reverseForShipment(ShipmentReversalCommand command) {
        UUID companyId = requireCompany();

        List<WalletTransaction> originals = new java.util.ArrayList<>(
                transactionRepository.findSettledByReferenceWithinCompany(
                        ReferenceType.SHIPMENT, command.shipmentNumber(), companyId));
        // Deterministic lock order across wallets, not the ledger's own creation order —
        // the same "never lock rows in caller-decided order" discipline the class javadoc's
        // row-locking rule implies, in case two entries here land on different branches.
        originals.sort(java.util.Comparator.comparing(WalletTransaction::getWalletId));

        java.util.Set<UUID> alreadyRefunded = reversedEntryIds(originals);
        List<WalletTransaction> reversals = new java.util.ArrayList<>();
        for (WalletTransaction original : originals) {
            // An entry an admin's payment mode switch already reversed (a booking or TO_PAY
            // debit, a commission) must not be reversed a second time by the cancellation.
            if (alreadyRefunded.contains(original.getId())) {
                continue;
            }
            // A reversal never itself gets reversed — SRF/ADJ entries this same method wrote
            // (or a manual adjustment) are not something a cancellation should undo again.
            if (original.getSubTransactionType() == SubTransactionType.SRF
                    || original.getSubTransactionType() == SubTransactionType.ADJ
                    || original.getSubTransactionType() == SubTransactionType.OPY) {
                continue;
            }

            try {
                reversals.add(postReversal(original, companyId, command.remarks()));
            } catch (RuntimeException e) {
                log.error("Could not reverse {} entry {} ({} {}) for cancelled shipment {}; "
                        + "reconcile manually", original.getSubTransactionType(),
                        original.getTransactionNo(), original.getAmount().toPlainString(),
                        original.getTransactionType(), command.shipmentNumber(), e);
            }
        }

        return reversals;
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public List<WalletTransaction> refundBookingDebit(ShipmentReversalCommand command) {
        return reverseUnreversed(command, SubTransactionType.SBK);
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public List<WalletTransaction> refundToPayReceiptDebit(ShipmentReversalCommand command) {
        return reverseUnreversed(command, SubTransactionType.TPY);
    }

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public List<WalletTransaction> reverseBookingCommission(ShipmentReversalCommand command) {
        return reverseUnreversed(command, SubTransactionType.COM);
    }

    /** What a delivery posts on the shipment's ledger (see {@code ShipmentServiceImpl.deliver}). */
    private static final java.util.Set<SubTransactionType> DELIVERY_POSTED = java.util.EnumSet.of(SubTransactionType.COD,
            SubTransactionType.DRS, SubTransactionType.DWC, SubTransactionType.COM, SubTransactionType.INS);

    @Override
    @Transactional
    @PreAuthorize(AUTHENTICATED)
    public List<WalletTransaction> reverseDeliveryEntries(ShipmentReversalCommand command, java.time.Instant deliveryRecordedAt) {
        UUID companyId = requireCompany();
        List<WalletTransaction> ledger = new java.util.ArrayList<>(
                transactionRepository.findSettledByReferenceWithinCompany(
                        ReferenceType.SHIPMENT, command.shipmentNumber(), companyId));
        java.util.Set<UUID> alreadyReversed = reversedEntryIds(ledger);
        // A little before the DELIVERED step, in case the clocks of the two writes differ.
        java.time.Instant since = deliveryRecordedAt == null ? null : deliveryRecordedAt.minusSeconds(5);
        List<WalletTransaction> reversals = new java.util.ArrayList<>();
        for (WalletTransaction original : ledger) {
            if (!DELIVERY_POSTED.contains(original.getSubTransactionType()) || alreadyReversed.contains(original.getId())
                    || since == null || original.getCreatedAt() == null || original.getCreatedAt().isBefore(since)) {
                continue;
            }
            try {
                reversals.add(postReversal(original, companyId, command.remarks()));
            } catch (RuntimeException e) {
                log.error("Could not reverse {} entry {} ({} {}) for shipment {} (delivery undone); reconcile manually",
                        original.getSubTransactionType(), original.getTransactionNo(), original.getAmount().toPlainString(),
                        original.getTransactionType(), command.shipmentNumber(), e);
            }
        }
        return reversals;
    }

    /** Reverses, on its own wallet, every settled entry of {@code reason} on the shipment not already reversed. */
    private List<WalletTransaction> reverseUnreversed(ShipmentReversalCommand command, SubTransactionType reason) {
        UUID companyId = requireCompany();
        List<WalletTransaction> originals = new java.util.ArrayList<>(
                transactionRepository.findSettledByReferenceWithinCompany(
                        ReferenceType.SHIPMENT, command.shipmentNumber(), companyId));
        java.util.Set<UUID> alreadyReversed = reversedEntryIds(originals);
        List<WalletTransaction> reversals = new java.util.ArrayList<>();
        for (WalletTransaction original : originals) {
            if (original.getSubTransactionType() == reason && !alreadyReversed.contains(original.getId())) {
                reversals.add(postReversal(original, companyId, command.remarks()));
            }
        }
        return reversals;
    }

    /**
     * Entries on this shipment's ledger that a reversal ({@code SRF}/{@code ADJ}, or an {@code OPY} credit-back) already answers. A
     * reversal names its original in its remarks ("reversing TXN-..."); an older refund credit that does
     * not is matched to a booking debit ({@code SBK}) of the same amount, oldest-first.
     */
    private static java.util.Set<UUID> reversedEntryIds(List<WalletTransaction> ledger) {
        java.util.Set<UUID> matched = new java.util.HashSet<>();
        List<WalletTransaction> unnamed = new java.util.ArrayList<>();
        for (WalletTransaction t : ledger) {
            // OPY (To-Pay paid online at delivery) answers the TPY debit it names, like a refund.
            if (t.getSubTransactionType() != SubTransactionType.SRF && t.getSubTransactionType() != SubTransactionType.ADJ
                    && t.getSubTransactionType() != SubTransactionType.OPY) {
                continue;
            }
            WalletTransaction named = t.getRemarks() == null ? null : ledger.stream()
                    .filter(o -> o.getTransactionNo() != null && !matched.contains(o.getId())
                            && t.getRemarks().contains("reversing " + o.getTransactionNo()))
                    .findFirst().orElse(null);
            if (named != null) {
                matched.add(named.getId());
            } else if (t.getSubTransactionType() == SubTransactionType.SRF) {
                unnamed.add(t);
            }
        }
        for (WalletTransaction t : unnamed) {
            ledger.stream()
                    .filter(d -> d.getSubTransactionType() == SubTransactionType.SBK && !matched.contains(d.getId())
                            && d.getAmount().compareTo(t.getAmount()) == 0)
                    .findFirst().ifPresent(d -> matched.add(d.getId()));
        }
        return matched;
    }

    private WalletTransaction postReversal(WalletTransaction original, UUID companyId, String remarks) {
        Wallet source = walletRepository.findByIdWithinCompany(original.getWalletId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, original.getWalletId()));
        // Locked through the wallet's own owner: a customer's wallet has no branch.
        Wallet wallet = lockOwned(Owner.of(source), companyId);
        requireOperational(wallet);

        boolean creditBack = original.isDebit();
        TransactionType type = creditBack ? TransactionType.CR : TransactionType.DR;
        SubTransactionType reason = creditBack ? SubTransactionType.SRF : SubTransactionType.ADJ;

        // The reversal carries the original's own reference, so a portal booking's refund stays with the booking.
        WalletTransaction entry = post(wallet, companyId, type, reason, original.getAmount(),
                original.getReferenceType(), original.getReferenceId(),
                remarks + " — reversing " + original.getTransactionNo(), null, null);

        log.info("Wallet {} {} {} {} reversing {} {} for shipment {} by {}",
                wallet.getWalletNumber(), creditBack ? "credited" : "debited", wallet.getCurrency(),
                original.getAmount().toPlainString(), original.getSubTransactionType(),
                original.getTransactionNo(), original.getReferenceId(), currentActor());
        auditService.record(
                creditBack ? AuditAction.WALLET_CREDITED : AuditAction.WALLET_DEBITED,
                ENTITY, wallet.getId(), ledgerDetails(wallet, entry));
        eventPublisher.publishEvent(creditBack
                ? new WalletEvent.WalletCredited(wallet.getId(), companyId, wallet.getBranchId(),
                        entry.getId(), reason, original.getAmount(), entry.getBalanceAfter(), Instant.now())
                : new WalletEvent.WalletDebited(wallet.getId(), companyId, wallet.getBranchId(),
                        entry.getId(), reason, original.getAmount(), entry.getBalanceAfter(), Instant.now()));

        return entry;
    }

    // ------------------------------------------------------- the only money path

    /**
     * Applies the balance change and writes the matching ledger entry, in that order and in
     * one transaction.
     *
     * <p>The order matters: {@code applyCredit} / {@code applyDebit} enforce the domain rules
     * (positive amount, operational wallet, no overdraft) and throw before anything is
     * written, so a refused operation leaves neither a balance change nor an orphan entry.
     */
    private WalletTransaction post(Wallet wallet, UUID companyId,
                                   TransactionType type, SubTransactionType reason,
                                   BigDecimal amount,
                                   ReferenceType referenceType, String referenceId, String remarks,
                                   String gateway, String paymentReference) {
        // Auto credit (V242): a branch debit that would leave the wallet below its floor is preceded by the company's
        // credit back up to the target, owed by the branch. Not for the repayment itself.
        if (!type.isCredit() && reason != SubTransactionType.ACP && !wallet.isCustomerWallet() && wallet.isActive()) {
            autoCreditBefore(wallet, companyId, Wallet.normalise(amount));
        }
        WalletTransaction entry = postEntry(wallet, companyId, type, reason, amount, referenceType, referenceId, remarks,
                gateway, paymentReference);
        // A recharge (online or manual) pays back what the branch owes first.
        if (type.isCredit() && (reason == SubTransactionType.WRC || reason == SubTransactionType.MCR)
                && !wallet.isCustomerWallet()) {
            repayAutoCredit(wallet, companyId, Wallet.normalise(amount), entry);
        }
        return entry;
    }

    private void autoCreditBefore(Wallet wallet, UUID companyId, BigDecimal debit) {
        WalletAutoCredit.Rule rule = autoCredit.ruleFor(wallet, companyId);
        BigDecimal projected = Wallet.normalise(wallet.getAvailableBalance()).subtract(debit);
        BigDecimal topUp = WalletAutoCredit.topUp(rule, projected, wallet.getAutoCreditDue());
        if (topUp.signum() <= 0) return;
        WalletTransaction credit = postEntry(wallet, companyId, TransactionType.CR, SubTransactionType.ACR, topUp,
                ReferenceType.MANUAL, null, "Auto credit: balance kept at " + rule.target().stripTrailingZeros().toPlainString()
                        + " (owed)", null, null);
        wallet.changeAutoCreditDue(topUp);
        walletRepository.save(wallet);
        log.info("Wallet {} auto-credited {} {} (owed now {})", wallet.getWalletNumber(), wallet.getCurrency(),
                topUp.toPlainString(), wallet.getAutoCreditDue().toPlainString());
        auditService.record(AuditAction.WALLET_CREDITED, ENTITY, wallet.getId(), ledgerDetails(wallet, credit));
        eventPublisher.publishEvent(new WalletEvent.WalletCredited(wallet.getId(), companyId, wallet.getBranchId(),
                credit.getId(), SubTransactionType.ACR, topUp, credit.getBalanceAfter(), Instant.now()));
    }

    private void repayAutoCredit(Wallet wallet, UUID companyId, BigDecimal credited, WalletTransaction recharge) {
        BigDecimal repay = WalletAutoCredit.repayment(wallet.getAutoCreditDue(), credited, wallet.getAvailableBalance());
        if (repay.signum() <= 0) return;
        WalletTransaction debit = postEntry(wallet, companyId, TransactionType.DR, SubTransactionType.ACP, repay,
                ReferenceType.MANUAL, recharge.getTransactionNo(), "Auto credit paid back from recharge "
                        + recharge.getTransactionNo(), null, null);
        wallet.changeAutoCreditDue(repay.negate());
        walletRepository.save(wallet);
        log.info("Wallet {} paid back {} {} of auto credit (owed now {})", wallet.getWalletNumber(), wallet.getCurrency(),
                repay.toPlainString(), wallet.getAutoCreditDue().toPlainString());
        auditService.record(AuditAction.WALLET_DEBITED, ENTITY, wallet.getId(), ledgerDetails(wallet, debit));
        eventPublisher.publishEvent(new WalletEvent.WalletDebited(wallet.getId(), companyId, wallet.getBranchId(),
                debit.getId(), SubTransactionType.ACP, repay, debit.getBalanceAfter(), Instant.now()));
    }

    /** Applies the balance change and writes the matching ledger entry (see {@link #post}). */
    private WalletTransaction postEntry(Wallet wallet, UUID companyId,
                                        TransactionType type, SubTransactionType reason,
                                        BigDecimal amount,
                                        ReferenceType referenceType, String referenceId, String remarks,
                                        String gateway, String paymentReference) {

        BigDecimal before = Wallet.normalise(wallet.getAvailableBalance());
        // TPY (TO_PAY received at branch) is a liability the branch owes the company the
        // instant the shipment lands, not a spend against float it must already have —
        // see Wallet.applyDebitAllowingOverdraft's own doc. Every other debit type still
        // enforces no-overdraft.
        BigDecimal after = type.isCredit() ? wallet.applyCredit(amount)
                : reason == SubTransactionType.TPY || reason == SubTransactionType.RTO
                        // Undoing a voided handover's credit: the money was credited, so it comes back regardless.
                        || referenceType == ReferenceType.CASH_HANDOVER ? wallet.applyDebitAllowingOverdraft(amount)
                : wallet.applyDebit(amount);

        WalletTransaction entry = WalletTransaction.builder()
                .transactionNo(nextTransactionNumber())
                .walletId(wallet.getId())
                .transactionType(type)
                .subTransactionType(reason)
                .amount(Wallet.normalise(amount))
                .balanceBefore(before)
                .balanceAfter(after)
                .referenceType(referenceType)
                .referenceId(referenceId)
                .remarks(remarks)
                .paymentGateway(gateway)
                .paymentReference(paymentReference)
                .build();

        WalletTransaction saved = transactionRepository.save(entry);
        walletRepository.save(wallet);
        return saved;
    }

    // ------------------------------------------------------------------ scoping

    /**
     * Which branch's wallet the caller is asking to read.
     *
     * <p>An admin may name any branch of their company. Anyone else gets their own — the
     * branch they are placed at, or the one they manage — and naming another branch answers
     * 404, because "that branch exists but is not yours" is information they should not have.
     */
    private UUID resolveBranchForRead(UUID requested, UUID companyId) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (isAdmin(caller)) {
            UUID branchId = requested != null ? requested : ownBranch(caller, companyId).orElse(null);
            if (branchId == null) {
                throw new BusinessRuleException(
                        "Name a branch: you are not assigned to one, so there is no wallet to default to.");
            }
            requireBranchExists(branchId, companyId);
            return branchId;
        }

        UUID own = ownBranch(caller, companyId).orElseThrow(() -> new BusinessRuleException(
                "You are not assigned to a branch, so you have no wallet to view."));
        if (requested != null && !requested.equals(own)) {
            throw new ResourceNotFoundException(ENTITY, requested);
        }
        return own;
    }

    /**
     * Which branch's wallet the caller is asking to change.
     *
     * <p>403 rather than 404 here, mirroring {@code BranchServiceImpl.requireManageable}: the
     * caller reached a branch of their own company that they may not act on, which is a
     * permission answer, not a hidden resource.
     */
    private UUID resolveBranchForWrite(UUID requested, UUID companyId) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (isAdmin(caller)) {
            UUID branchId = requested != null ? requested : ownBranch(caller, companyId).orElse(null);
            if (branchId == null) {
                throw new BusinessRuleException(
                        "Name the branch whose wallet this affects.");
            }
            requireBranchExists(branchId, companyId);
            return branchId;
        }

        UUID own = ownBranch(caller, companyId).orElseThrow(() -> new BusinessRuleException(
                "You are not assigned to a branch, so you have no wallet to transact on."));
        if (requested != null && !requested.equals(own)) {
            throw new ForbiddenException("You may only transact on the wallet of your own branch.");
        }
        return own;
    }

    /** The branch a non-admin caller belongs to: their placement, else the one they manage. */
    private Optional<UUID> ownBranch(AuthenticatedUser caller, UUID companyId) {
        Optional<UUID> placement = branchDirectory.branchOfUser(caller.userId(), companyId);
        if (placement.isPresent()) {
            return placement;
        }
        return branchDirectory.branchManagedBy(caller.userId(), companyId);
    }

    private boolean isAdmin(AuthenticatedUser caller) {
        return caller.hasRole(Roles.COMPANY_ADMIN) || caller.isSuperAdmin();
    }

    // ------------------------------------------------------------------ helpers

    /** Locks the wallet of whichever owner this is, creating a customer's if it does not exist yet. */
    private Wallet lockOwned(Owner owner, UUID companyId) {
        if (!owner.isCustomer()) {
            return lockOrThrow(owner.branchId(), companyId);
        }
        // Ensure the wallet exists before taking the row lock, for the same reason as lockOrThrow.
        customerWallets.provisionForCustomer(companyId, owner.customerId());
        return walletRepository.lockByCustomerIdWithinCompany(owner.customerId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, owner.customerId()));
    }

    private Wallet lockOrThrow(UUID branchId, UUID companyId) {
        // Ensure the wallet exists before taking the row lock — FOR UPDATE on no rows
        // locks nothing and would let two callers both proceed to create one.
        getOrCreateForBranch(branchId);
        return walletRepository.lockByBranchIdWithinCompany(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, branchId));
    }

    private void requireBranchExists(UUID branchId, UUID companyId) {
        if (branchId == null) {
            throw new BusinessRuleException("A branch is required.");
        }
        branchDirectory.findBranch(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
    }

    private void requireOperational(Wallet wallet) {
        if (!wallet.isActive()) {
            throw new BusinessRuleException(
                    "Wallet %s is %s and cannot accept transactions."
                            .formatted(wallet.getWalletNumber(),
                                    wallet.getStatus().name().toLowerCase()));
        }
    }

    private static BigDecimal requirePositiveAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessRuleException("Amount must be greater than zero.");
        }
        return Wallet.normalise(amount);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessRuleException("'%s' is required to settle a recharge.".formatted(field));
        }
        return value.trim();
    }

    /** The credit reasons that are commission. */
    private static final List<SubTransactionType> COMMISSION_REASONS =
            List.of(SubTransactionType.COM, SubTransactionType.DRS);

    private String nextWalletNumber() {
        for (int attempt = 0; attempt < NUMBER_ATTEMPTS; attempt++) {
            String candidate = WalletNumberGenerator.walletNumber();
            if (!walletRepository.existsByWalletNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not generate a unique wallet number in " + NUMBER_ATTEMPTS + " attempts");
    }

    private String nextTransactionNumber() {
        for (int attempt = 0; attempt < NUMBER_ATTEMPTS; attempt++) {
            String candidate = WalletNumberGenerator.transactionNumber();
            if (!transactionRepository.existsByTransactionNo(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not generate a unique transaction number in " + NUMBER_ATTEMPTS + " attempts");
    }

    private Map<String, Object> ledgerDetails(Wallet wallet, WalletTransaction entry) {
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("walletNumber", wallet.getWalletNumber());
        details.put("transactionNo", entry.getTransactionNo());
        details.put("transactionType", entry.getTransactionType().name());
        details.put("subTransactionType", entry.getSubTransactionType().name());
        details.put("amount", entry.getAmount().toPlainString());
        details.put("balanceBefore", entry.getBalanceBefore().toPlainString());
        details.put("balanceAfter", entry.getBalanceAfter().toPlainString());
        details.put("referenceId", entry.getReferenceId());
        return details;
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. A wallet belongs to a branch of a "
                        + "company, so this operation must be performed by a user of that company."));
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUser()
                .map(user -> user.email() == null ? user.userId().toString() : user.email())
                .orElse("system");
    }
}
