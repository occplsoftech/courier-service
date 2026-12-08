package com.courier.modules.customerportal.api;

import com.courier.modules.customerportal.rates.application.PortalShipmentBackfillService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** <b>Temporary (2026-12):</b> issue the shipment numbers of a customer's portal bookings left as pickup requests only. */
@RestController
@RequestMapping("/api/v1/customers/{customerId}/portal-bookings/issue-shipments")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Portal Access", description = "A business customer's portal access, managed by staff")
public class PortalShipmentBackfillController {

    private final PortalShipmentBackfillService service;

    @PostMapping
    @Operation(summary = "Issue shipment numbers for portal bookings that are pickup requests only (temporary)",
            description = "COMPANY_ADMIN. Every booked OCCPL Network portal booking of the customer without a shipment number is "
                    + "issued from its own quote, with the number its pickup reserved, at the pickup pincode's branch or the "
                    + "customer's home branch. One line per booking: issued with the number, or why not. Safe to repeat.")
    public ApiResponse<List<PortalShipmentBackfillService.Line>> issue(@PathVariable UUID customerId) {
        List<PortalShipmentBackfillService.Line> lines = service.issuePending(customerId);
        long issued = lines.stream().filter(PortalShipmentBackfillService.Line::issued).count();
        return ApiResponse.success(lines, issued + " of " + lines.size() + " booking(s) now have a shipment number");
    }
}
