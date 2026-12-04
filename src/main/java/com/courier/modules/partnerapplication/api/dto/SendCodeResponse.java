package com.courier.modules.partnerapplication.api.dto;

/** A code was sent; it is valid this many seconds. */
public record SendCodeResponse(boolean sent, long expiresInSeconds) {
}
