package com.courier.modules.finance.domain;

/** The app an admin sent money with (V247); shown in the entry's remarks. */
public enum UpiApp {
    GOOGLE_PAY("Google Pay"),
    PHONEPE("PhonePe"),
    PAYTM("Paytm"),
    OTHER_UPI("UPI");

    private final String label;

    UpiApp(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
