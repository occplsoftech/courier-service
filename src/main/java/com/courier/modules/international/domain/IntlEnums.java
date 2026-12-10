package com.courier.modules.international.domain;

/** The fixed choices of an international booking (V249 check constraints). */
public final class IntlEnums {

    private IntlEnums() {
    }

    public enum Direction { EXPORT, IMPORT }

    public enum BillType { CASH, CREDIT }

    public enum Product { DOCUMENT, NON_DOCUMENT }

    public enum PayBy { CASH, UPI, CARD, BANK_TRANSFER, CREDIT }

    public enum KycType { GSTIN, AADHAAR, PAN, PASSPORT, IEC }

    public enum Status { BOOKED, CANCELLED }
}
