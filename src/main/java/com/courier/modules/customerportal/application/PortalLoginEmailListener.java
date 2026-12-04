package com.courier.modules.customerportal.application;

import com.courier.modules.auth.application.CustomerPortalAccountService;
import com.courier.modules.customer.application.event.CustomerEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * A business customer signs in to the portal with its current email: when the company saves the customer, its portal
 * login (if it has one) takes the customer's email. Synchronous, in the customer update's transaction, so an email
 * another account already uses refuses the save instead of leaving the two out of step.
 */
@Component
@RequiredArgsConstructor
public class PortalLoginEmailListener {

    private final CustomerPortalAccountService accounts;

    @EventListener
    public void on(CustomerEvent.CustomerEmailSaved event) {
        accounts.changeEmail(event.companyId(), event.customerId(), event.email());
    }
}
