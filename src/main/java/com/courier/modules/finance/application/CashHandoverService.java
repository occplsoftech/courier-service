package com.courier.modules.finance.application;

import com.courier.modules.finance.domain.CashHandover;
import com.courier.modules.finance.domain.CashHandoverKind;
import com.courier.modules.finance.domain.CashHandoverMode;
import com.courier.modules.finance.domain.ExpenseCategory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Cash a branch user hands over. V234: it can be handed to another user of the branch, who approves or rejects it; the
 * amount then moves from the giver's outstanding cash to the receiver's. Handovers and expenses never touch the wallet
 * (owner, 2026-12-08).
 *
 * <p>Cash a branch user hands over. The user who holds the cash {@linkplain #submit submits} it with a proof image; a
 * branch manager, the branch's ACCOUNTS desk or a company admin views the proof and {@linkplain #approve approves} or
 * {@linkplain #reject rejects} it. Only approved handovers settle the user's outstanding cash on the User Performance
 * Report; the branch wallet is never touched. See {@link FinanceBranchScope} for who may do what.
 */
public interface CashHandoverService {

    record UploadProofCommand(byte[] content, String filename, String contentType) {
    }

    /**
     * @param branchId     the branch the cash belongs to; null = the caller's own. A branch-bound caller naming another
     *                     branch gets a 404
     * @param handoverDate the day the cash changed hands / was deposited (IST); today when null, never in the future
     * @param proofImageUrl from {@link #uploadProof}; required
     */
    record SubmitCommand(UUID branchId, BigDecimal amount, CashHandoverMode mode, String reference, String remarks,
                         LocalDate handoverDate, String proofImageUrl, CashHandoverKind kind, ExpenseCategory category,
                         /** V234: the user of the branch the cash is handed to (they approve it); null = the branch desk. */
                         UUID toUserId,
                         /** V236: a shipment whose payment is pending; approving the handover turns it PAID. */
                         String shipmentNumber) {
        /** V234: a handover to a colleague or the branch desk. */
        public SubmitCommand(UUID branchId, BigDecimal amount, CashHandoverMode mode, String reference, String remarks,
                             LocalDate handoverDate, String proofImageUrl, CashHandoverKind kind, ExpenseCategory category,
                             UUID toUserId) {
            this(branchId, amount, mode, reference, remarks, handoverDate, proofImageUrl, kind, category, toUserId, null);
        }

        /** A handover or expense to the branch desk (V206). */
        public SubmitCommand(UUID branchId, BigDecimal amount, CashHandoverMode mode, String reference, String remarks,
                             LocalDate handoverDate, String proofImageUrl, CashHandoverKind kind, ExpenseCategory category) {
            this(branchId, amount, mode, reference, remarks, handoverDate, proofImageUrl, kind, category, null, null);
        }

        /** A handover (V191). */
        public SubmitCommand(UUID branchId, BigDecimal amount, CashHandoverMode mode, String reference, String remarks,
                             LocalDate handoverDate, String proofImageUrl) {
            this(branchId, amount, mode, reference, remarks, handoverDate, proofImageUrl, CashHandoverKind.HANDOVER, null, null, null);
        }
    }

    /** Stores a proof image (JPEG / PNG / WEBP / HEIC) and returns its URL for {@link #submit}. */
    String uploadProof(UploadProofCommand command);

    /** The signed-in user hands over their own cash. Starts PENDING. */
    CashHandover submit(SubmitCommand command);

    /** The receiver saw the proof and the money: PENDING → APPROVED. Never your own handover. */
    CashHandover approve(UUID handoverId, String note);

    /** The receiver refuses it, with a reason: PENDING → REJECTED. Never your own handover. */
    CashHandover reject(UUID handoverId, String reason);

    /** An approved handover found to be wrong: APPROVED → VOIDED. Whoever approved it, or a company admin. */
    CashHandover voidHandover(UUID handoverId, String reason);

    /** A branch's handovers dated in the window, newest first; a caller without team access sees only their own.
     *  {@code userId} narrows to one user. */
    List<CashHandover> list(UUID branchId, LocalDate from, LocalDate to, UUID userId);

    /** Every handover of the branch waiting for approval, whatever its date, oldest first (own only without team
     *  access). */
    List<CashHandover> pending(UUID branchId);

    /**
     * A cash booking paid by QR/UPI into a company admin's account (V235): raises a PENDING handover (kind UPI_BOOKING,
     * mode UPI, reference = the shipment number) from the booking user to that admin, who approves it. Until then the
     * amount is outstanding on the booking user. Never touches the wallet.
     */
    record UpiBookingCommand(UUID branchId, UUID bookingUserId, UUID adminUserId, BigDecimal amount, String shipmentNumber) {
    }

    CashHandover recordUpiBooking(UpiBookingCommand command);

    /**
     * Money a company admin sent to a user by Google Pay / PhonePe / UPI (V247).
     *
     * @param userId        who got the money: an active user of the branch, not the admin
     * @param app           how it was sent; null = UPI
     * @param reference     the UPI transaction id (UTR), optional
     * @param givenOn       the day it was sent (IST); today when null, never in the future
     * @param proofImageUrl a screenshot from {@link #uploadProof}, optional
     */
    record GiveCommand(UUID branchId, UUID userId, BigDecimal amount, com.courier.modules.finance.domain.UpiApp app,
                       String reference, String remarks, LocalDate givenOn, String proofImageUrl) {
    }

    /** A company admin records money sent to a user: APPROVED at once, it adds to that user's outstanding cash. */
    CashHandover give(GiveCommand command);

    /**
     * A debit from a user's petty cash (V279), e.g. cash handed or sent to the wrong user by mistake.
     *
     * @param userId  whose cash in hand it comes off: an active user of the branch, not the admin
     * @param reason  why; required
     * @param takenOn the day it applies (IST); today when null, never in the future
     */
    record TakeCommand(UUID branchId, UUID userId, BigDecimal amount, String reason, LocalDate takenOn) {
    }

    /** A company admin takes an amount off a user's cash in hand: APPROVED at once; voiding it puts it back. */
    CashHandover take(TakeCommand command);

    /** Who a company admin can send money to: the branch's active users, the admin left out (V247). */
    List<com.courier.modules.finance.domain.BranchDirectoryPort.UserRef> giveTargets(UUID branchId);

    /** The company admins a QR/UPI booking can be paid into (V235). */
    List<com.courier.modules.finance.domain.BranchDirectoryPort.UserRef> upiReceivers();

    /** Fails unless {@code userId} is an active company admin (who a QR/UPI booking can be paid into). */
    void requireUpiReceiver(UUID userId);

    /** Who the caller can hand cash to (V234): the branch's active users, the caller left out. */
    List<Recipient> recipients(UUID branchId);

    /** Someone cash can be handed to; {@code branchManager} when they hold the branch-manager role of the branch. */
    record Recipient(com.courier.modules.finance.domain.BranchDirectoryPort.UserRef user, boolean branchManager) {
    }

    /**
     * V236: the shipment a handover may name, with what is due on it. Refused when it is not the branch's shipment,
     * has no pending payment, is cancelled, or another handover for it is waiting.
     */
    com.courier.modules.finance.domain.ShipmentPaymentPort.Due shipmentDue(UUID branchId, String shipmentNumber);
}
