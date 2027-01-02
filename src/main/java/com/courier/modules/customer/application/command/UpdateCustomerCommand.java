package com.courier.modules.customer.application.command;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerType;

import java.math.BigDecimal;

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
        String customerCode,
        /** The GST rate on this customer's invoices; null = the company's Credit customer GST %. */
        BigDecimal gstPercentage,
        /** The From pincode when booking; blank = the billing pincode, null = leave it as it is. */
        String fromPincode,
        /** The name on this customer's invoices; blank = the customer's own name, null = leave it as it is. */
        String billingName,
        /** The sender address when booking; blank = the billing address, null = leave it as it is. */
        String fromAddress
) {
    /** Without a GST rate, From pincode, From address or billing name of its own. */
    public UpdateCustomerCommand(CustomerType customerType, String companyName, String firstName, String middleName,
                                 String lastName, String mobile, String alternateMobile, String email,
                                 String gstNumber, String panNumber, String website, boolean whatsappEnabled,
                                 boolean smsEnabled, boolean emailEnabled, String contactPerson,
                                 CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
                                 String billingAddressLine1, String billingAddressLine2, String billingCity,
                                 String billingState, String billingPincode, Long expectedVersion,
                                 String customerCode) {
        this(customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile,
             email, gstNumber, panNumber, website, whatsappEnabled, smsEnabled, emailEnabled,
             contactPerson, defaultPaymentMode, billingFrequency, billingAddressLine1,
             billingAddressLine2, billingCity, billingState, billingPincode, expectedVersion,
             customerCode, null, null, null, null);
    }
}
