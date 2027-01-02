package com.courier.modules.customer.api.dto;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Body of {@code POST /api/v1/customers}. {@code COMPANY_ADMIN}, {@code BRANCH_MANAGER}
 * or an operator booking at the counter.
 *
 * <p>Not accepted: {@code companyId} (from the JWT), {@code status} (a new customer
 * starts ACTIVE). {@code customerCode} is optional — blank generates one. GST is
 * mandatory only when {@code customerType} is {@code BUSINESS}, enforced server-side
 * because it depends on another field.
 */
@Schema(name = "CreateCustomerRequest", description = "New customer within the caller's company")
public record CreateCustomerRequest(

        @Size(max = 50)
        @Pattern(regexp = "^$|^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$",
                message = "3-50 chars of letters, digits, space, hyphen or underscore")
        @Schema(description = "Blank generates one: the next OCCPL0001 number for a business customer, a random CUST code for an individual", example = "OCCPL0191") String customerCode,

        @NotNull CustomerType customerType,

        @Size(max = 150) String companyName,

        @NotBlank @Size(max = 100) String firstName,
        @Size(max = 100) String middleName,
        @NotBlank @Size(max = 100) String lastName,

        @NotBlank
        @Pattern(regexp = "^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String mobile,
        @Pattern(regexp = "^$|^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String alternateMobile,

        @Email @Size(max = 255) String email,

        @Pattern(regexp = "^$|^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$",
                message = "must be a valid 15-character GSTIN")
        @Schema(description = "Mandatory when customerType is BUSINESS", example = "27ABCDE1234F1Z5")
        String gstNumber,

        @Pattern(regexp = "^$|^[A-Z]{5}[0-9]{4}[A-Z]$", message = "must be a valid 10-character PAN")
        String panNumber,

        @Pattern(regexp = "^$|^https?://[^\\s]{3,245}$", message = "must be a web address starting with http:// or https://")
        @Schema(description = "The customer's brand website", example = "https://www.acme.in") String website,

        @Schema(description = "Communication preference — defaults to true when omitted") Boolean whatsappEnabled,
        @Schema(description = "Communication preference — defaults to true when omitted") Boolean smsEnabled,
        @Schema(description = "Communication preference — defaults to true when omitted") Boolean emailEnabled,
        @Size(max = 150) String contactPerson,
        @Schema(description = "Defaults to PAID when omitted") CustomerPaymentMode defaultPaymentMode,
        @Schema(description = "Defaults to MONTHLY when omitted") BillingFrequency billingFrequency,
        @Size(max = 255) String billingAddressLine1,
        @Size(max = 255) String billingAddressLine2,
        @Size(max = 100) String billingCity,
        @Size(max = 100) String billingState,
        @Pattern(regexp = "^$|^[0-9]{6}$", message = "must be a 6-digit pincode") String billingPincode,

        @DecimalMin("0.0") @DecimalMax("100.0") @Digits(integer = 3, fraction = 2)
        @Schema(description = "GST % on this customer's invoices, 0–100. Null = the company's Credit customer GST %. "
                + "Only a company admin may change it", example = "18.00") BigDecimal gstPercentage,

        @Pattern(regexp = "^$|^[0-9]{6}$", message = "must be a 6-digit pincode")
        @Schema(description = "From pincode when booking this customer's shipments; null = the billing pincode", example = "411019")
        String fromPincode,

        @Size(max = 200)
        @Schema(description = "Name on this customer's invoices; null = the customer's own name", example = "Acme Traders Pvt Ltd")
        String billingName,

        @Size(max = 500)
        @Schema(description = "Sender address when booking this customer's shipments; null = the billing address", example = "Gate 4, MIDC Bhosari, Pune")
        String fromAddress
) {
}
