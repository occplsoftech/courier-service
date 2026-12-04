package com.courier.modules.customerportal.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Business customers on the Credit payment mode are billed by the company and see no money in the customer portal: no prices,
 * charges, totals, spend, wallet or invoices. This decides, per request, whether the signed-in portal user is such a customer.
 */
@Component
@RequiredArgsConstructor
public class CreditCustomerAmounts {

    static final String NOT_SHOWN = "Amounts are not shown for credit accounts. Contact your courier company for billing.";

    private final CurrentCustomerResolver resolver;
    private final CustomerPortalLookup customers;

    /** True when the caller is a portal customer whose business customer is set to the Credit payment mode. */
    public boolean hidden() {
        var user = SecurityUtils.getCurrentUser().orElse(null);
        if (user == null || !user.hasRole(Roles.CUSTOMER)) {
            return false;
        }
        try {
            ActingCustomer acting = resolver.require();
            return customers.findActiveBusinessCustomer(acting.companyId(), acting.customerId())
                    .map(c -> c.getDefaultPaymentMode() == CustomerPaymentMode.CREDIT).orElse(false);
        } catch (RuntimeException noAccess) {
            return false; // the request itself is refused elsewhere
        }
    }

    /** Refuses a money-only feature (wallet, invoices) for a Credit customer. */
    public void requireShown() {
        if (hidden()) {
            throw new ForbiddenException(ErrorCode.ACCESS_DENIED, NOT_SHOWN);
        }
    }
}
