package com.courier.modules.forwarding.shipway.infrastructure;

/** Shipway could not be reached or refused the call. {@code credentials}: the username / licence key were refused. */
public class ShipwayException extends RuntimeException {

    private final boolean credentials;

    public ShipwayException(String message, boolean credentials) {
        super(message);
        this.credentials = credentials;
    }

    public boolean credentials() {
        return credentials;
    }
}
