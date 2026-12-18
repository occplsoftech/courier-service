package com.courier.modules.finance.domain;

import com.courier.shared.exception.BusinessRuleException;

import java.util.Arrays;
import java.util.List;

/**
 * Why a wallet entry happened.
 *
 * <p>Each constant carries the direction it is allowed to appear in, so a caller cannot
 * file a "shipment booking" as a credit or a "wallet recharge" as a debit. A handful are
 * genuinely {@link Direction#BOTH} — a settlement or an adjustment can legitimately move
 * money either way — and those are the only ones where the caller chooses.
 *
 * <p>The stored form is the three-letter code (the enum name). It is part of the wire
 * contract and of every exported statement, so a constant is never renamed or reused.
 */
public enum SubTransactionType {

    WRC(Direction.CREDIT, "Wallet Recharge"),
    SBK(Direction.DEBIT, "Shipment Booking"),
    SRF(Direction.CREDIT, "Shipment Refund"),
    COD(Direction.BOTH, "COD Settlement"),
    TPY(Direction.DEBIT, "TO_PAY Received At Branch"),
    COM(Direction.BOTH, "Commission"),
    BST(Direction.BOTH, "Branch Settlement"),
    MCR(Direction.CREDIT, "Manual Credit"),
    MDB(Direction.DEBIT, "Manual Debit"),
    TRI(Direction.CREDIT, "Transfer In"),
    TRO(Direction.DEBIT, "Transfer Out"),
    ADJ(Direction.BOTH, "Adjustment"),
    PNL(Direction.DEBIT, "Penalty"),
    DRS(Direction.CREDIT, "DRS Commission"),
    DWC(Direction.CREDIT, "Delivery Weight Commission"),
    /** A customer's return-to-sender charge (Phase 12.1); may take the wallet below zero, like TPY. */
    RTO(Direction.DEBIT, "RTO Charge"),
    /** A customer's installation charge, recorded at delivery (V218); may take the wallet below zero, like RTO. */
    INS(Direction.DEBIT, "Installation Charge"),
    /** The company tops a branch wallet back up when a debit would leave it below its floor (V242); owed back. */
    ACR(Direction.CREDIT, "Auto Credit"),
    /** A recharge paying back auto credit the branch owed. */
    ACP(Direction.DEBIT, "Auto Credit Repayment"),
    /**
     * A To-Pay shipment's customer paid online (Razorpay) at delivery: the money is in the company's account, so the
     * delivery branch's {@code TPY} in-scan debit is credited back. Posted by the system only.
     */
    OPY(Direction.CREDIT, "Online Payment At Delivery");

    /** Which {@link TransactionType} a reason may be filed under. */
    public enum Direction {
        CREDIT, DEBIT, BOTH
    }

    private final Direction direction;
    private final String label;

    SubTransactionType(Direction direction, String label) {
        this.direction = direction;
        this.label = label;
    }

    public Direction getDirection() {
        return direction;
    }

    public String getLabel() {
        return label;
    }

    public boolean supports(TransactionType type) {
        return switch (direction) {
            case BOTH -> true;
            case CREDIT -> type == TransactionType.CR;
            case DEBIT -> type == TransactionType.DR;
        };
    }

    /** Reasons that may be used on a credit — what a manual-credit dropdown offers. */
    public static List<SubTransactionType> creditable() {
        return Arrays.stream(values()).filter(s -> s.supports(TransactionType.CR) && !s.isSystemPosted()).toList();
    }

    /** Reasons that may be used on a debit. */
    public static List<SubTransactionType> debitable() {
        return Arrays.stream(values()).filter(s -> s.supports(TransactionType.DR) && !s.isSystemPosted()).toList();
    }

    /**
     * @throws BusinessRuleException (422) if the reason cannot be filed under this
     *         direction — e.g. a shipment booking recorded as a credit
     */
    /** Auto credit and its repayment are posted by the wallet itself, never chosen by a person. */
    public boolean isAutoCredit() {
        return this == ACR || this == ACP;
    }

    /** Never chosen by a person: auto credit and its repayment, and the online-payment credit-back at delivery. */
    public boolean isSystemPosted() {
        return isAutoCredit() || this == OPY;
    }

    public void requireSupports(TransactionType type) {
        if (isSystemPosted()) {
            throw new com.courier.shared.exception.BusinessRuleException(label + " is posted automatically and cannot be entered by hand.");
        }
        if (!supports(type)) {
            throw new BusinessRuleException(
                    "'%s' (%s) cannot be recorded as a %s."
                            .formatted(name(), label, type.getLabel().toLowerCase()));
        }
    }
}
