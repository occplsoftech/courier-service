package com.courier.modules.customer.application.command;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerType;

/** Full replacement of the editable fields. A blank {@code customerCode} keeps the current code. */
public record UpdateCustomerCommand(
        CustomerType customerType,
        String companyName,
        String firstName,
        String middleName,
        String lastName,
        String mobile,
        String alternateMobile,
        String email,
        String gstNumber,
        String panNumber,
        String website,
        boolean whatsappEnabled,
        boolean smsEnabled,
        boolean emailEnabled,
        String contactPerson,
        CustomerPaymentMode defaultPaymentMode,
        BillingFrequency billingFrequency,
        String billingAddressLine1,
        String billingAddressLine2,
        String billingCity,
        String billingState,
        String billingPincode,
        Long expectedVersion,
        String customerCode
) {
}
