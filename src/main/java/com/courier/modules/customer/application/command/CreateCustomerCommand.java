package com.courier.modules.customer.application.command;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerType;

import java.math.BigDecimal;

/**
 * @param customerCode blank/null means "generate one" — see {@code CustomerCodeGenerator}
 */
public record CreateCustomerCommand(
        String customerCode,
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
        /** Null means "default true" — see {@code CustomerServiceImpl.create}. */
        Boolean whatsappEnabled,
        Boolean smsEnabled,
        Boolean emailEnabled,
        String contactPerson,
        CustomerPaymentMode defaultPaymentMode,
        BillingFrequency billingFrequency,
        String billingAddressLine1,
        String billingAddressLine2,
        String billingCity,
        String billingState,
        String billingPincode,
        /** The GST rate on this customer's invoices; null = the company's Credit customer GST %. */
        BigDecimal gstPercentage,
        /** The From pincode when booking; null = the billing pincode. */
        String fromPincode,
        /** The name on this customer's invoices; null = the customer's own name. */
        String billingName,
        /** The sender address when booking; null = the billing address. */
        String fromAddress
) {
    /** Without a GST rate, From pincode, From address or billing name of its own. */
    public CreateCustomerCommand(String customerCode, CustomerType customerType, String companyName, String firstName,
                                 String middleName, String lastName, String mobile, String alternateMobile,
                                 String email, String gstNumber, String panNumber, String website,
                                 Boolean whatsappEnabled, Boolean smsEnabled, Boolean emailEnabled,
                                 String contactPerson, CustomerPaymentMode defaultPaymentMode,
                                 BillingFrequency billingFrequency, String billingAddressLine1,
                                 String billingAddressLine2, String billingCity, String billingState,
                                 String billingPincode) {
        this(customerCode, customerType, companyName, firstName, middleName, lastName, mobile,
             alternateMobile, email, gstNumber, panNumber, website, whatsappEnabled, smsEnabled,
             emailEnabled, contactPerson, defaultPaymentMode, billingFrequency,
             billingAddressLine1, billingAddressLine2, billingCity, billingState, billingPincode, null, null, null, null);
    }
}
