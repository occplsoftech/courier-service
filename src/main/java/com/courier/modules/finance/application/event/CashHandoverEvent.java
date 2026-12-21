package com.courier.modules.finance.application.event;

import com.courier.modules.finance.domain.CashHandoverMode;
import com.courier.modules.finance.domain.CashHandoverStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A cash handover was submitted, approved, rejected or voided. Published inside the handover's own transaction and
 * acted on only after it commits ({@link CashHandoverNotificationListener}), so nobody is told about a handover that
 * rolled back, and a notification failure never undoes one.
 *
 * @param status the handover's status after this change (PENDING = just submitted)
 * @param actor  who did it: the user handing over (submitted), or the approver (approved / rejected / voided)
 * @param note   the rejection or void reason, or the approver's note; null when none
 */
public record CashHandoverEvent(UUID companyId, UUID handoverId, UUID branchId, UUID userId, UUID actor,
                                CashHandoverStatus status, BigDecimal amount, CashHandoverMode mode,
                                LocalDate handoverDate, String note, String expenseCategory,
                                /** V234: the colleague it was handed to (they decide); null = the branch desk. */
                                UUID toUserId,
                                /** V247: money an admin sent to {@link #toUserId}; it adds to their cash in hand. */
                                boolean cashGiven,
                                /** V279: a company admin debited {@link #toUserId}'s petty cash. */
                                boolean cashTaken) {

    public CashHandoverEvent(UUID companyId, UUID handoverId, UUID branchId, UUID userId, UUID actor,
                             CashHandoverStatus status, BigDecimal amount, CashHandoverMode mode,
                             LocalDate handoverDate, String note, String expenseCategory, UUID toUserId,
                             boolean cashGiven) {
        this(companyId, handoverId, branchId, userId, actor, status, amount, mode, handoverDate, note, expenseCategory,
                toUserId, cashGiven, false);
    }

    public CashHandoverEvent(UUID companyId, UUID handoverId, UUID branchId, UUID userId, UUID actor,
                             CashHandoverStatus status, BigDecimal amount, CashHandoverMode mode,
                             LocalDate handoverDate, String note, String expenseCategory, UUID toUserId) {
        this(companyId, handoverId, branchId, userId, actor, status, amount, mode, handoverDate, note, expenseCategory,
                toUserId, false);
    }

    /** A handover or expense to the branch desk. */
    public CashHandoverEvent(UUID companyId, UUID handoverId, UUID branchId, UUID userId, UUID actor,
                             CashHandoverStatus status, BigDecimal amount, CashHandoverMode mode,
                             LocalDate handoverDate, String note, String expenseCategory) {
        this(companyId, handoverId, branchId, userId, actor, status, amount, mode, handoverDate, note, expenseCategory, null);
    }

    /** A handover (no expense category). */
    public CashHandoverEvent(UUID companyId, UUID handoverId, UUID branchId, UUID userId, UUID actor,
                             CashHandoverStatus status, BigDecimal amount, CashHandoverMode mode,
                             LocalDate handoverDate, String note) {
        this(companyId, handoverId, branchId, userId, actor, status, amount, mode, handoverDate, note, null, null);
    }

    /** An expense paid from cash in hand (V206); {@link #expenseCategory} is its label. */
    public boolean expense() {
        return expenseCategory != null;
    }
}
