package com.courier.modules.partnerapplication.domain;

/** What a business client wants from us. */
public enum ClientService {
    DOMESTIC_PARCEL("Parcels within India"),
    DOCUMENT("Documents"),
    COD("Cash on delivery"),
    REVERSE_PICKUP("Reverse pickup"),
    HEAVY_CARGO("Heavy cargo"),
    INTERNATIONAL("International");

    private final String label;

    ClientService(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
