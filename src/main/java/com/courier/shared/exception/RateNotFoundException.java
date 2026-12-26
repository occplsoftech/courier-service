package com.courier.shared.exception;

/**
 * No rate is set up for what is being priced (customer, service, destination or weight). Apart from the other refusals
 * (an unserviceable pincode, a service that is not offered) because a credit booking may go ahead without a rate when
 * the company allows it.
 */
public class RateNotFoundException extends BusinessRuleException {

    public RateNotFoundException(String message) {
        super(message);
    }
}
