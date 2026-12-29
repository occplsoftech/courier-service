package com.courier.modules.customerbilling.api;

import com.courier.modules.customerbilling.application.CustomerGst;
import com.courier.modules.customerbilling.application.CustomerInvoiceGenerator;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

/** The GST a booking for a business customer carries, for the booking screens. Company staff only. */
@RestController
@RequestMapping("/api/v1/customer-gst")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Billing", description = "Business customer invoices and receipts")
public class CustomerGstController {

    private final CustomerGst customerGst;

    /** {@code intraState}: CGST + SGST, half the rate each; otherwise IGST. */
    public record CustomerGstResponse(BigDecimal gstPercent, boolean intraState, String supplyState) {
    }

    @GetMapping("/{customerId}")
    @PreAuthorize("isAuthenticated() and !hasRole('" + Roles.CUSTOMER + "')")
    @Operation(summary = "A business customer's GST % and whether it is CGST + SGST or IGST")
    public ApiResponse<CustomerGstResponse> get(@PathVariable UUID customerId) {
        CustomerInvoiceGenerator.TaxContext t = customerGst.of(customerId);
        return ApiResponse.success(new CustomerGstResponse(t.gstPercent(), t.intraState(), t.supplyState()));
    }
}
