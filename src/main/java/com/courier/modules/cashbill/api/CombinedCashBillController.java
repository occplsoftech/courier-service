package com.courier.modules.cashbill.api;

import com.courier.modules.cashbill.application.CashBillService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/cash-bills")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Cash Bills", description = "GST bill of a cash (Paid) booking without a business customer")
public class CombinedCashBillController {

    private final CashBillService service;

    public record CombinedRequest(List<UUID> shipmentIds, String customerName, String customerAddress, String customerGstin,
                                  Boolean gst, BigDecimal gstPercent) {
    }

    public record PreviewResponse(List<CashBillService.PreviewShipment> shipments, boolean differentCustomers,
                                  CashBillController.StateResponse state) {
    }

    @PostMapping("/preview")
    @Operation(summary = "What one cash bill for several shipments would show",
            description = "Issues nothing. `state.notAllowed` says why the shipments cannot be on one bill; each shipment's own reason is in "
                    + "`shipments[].problem`. `differentCustomers`: the bookings name more than one sender. Only `shipmentIds`, `gst` "
                    + "and `gstPercent` are read.")
    public ApiResponse<PreviewResponse> preview(@RequestBody CombinedRequest r) {
        CashBillService.Preview p = service.preview(r.shipmentIds(), r.gst(), r.gstPercent());
        return ApiResponse.success(new PreviewResponse(p.shipments(), p.differentCustomers(),
                CashBillController.StateResponse.of(p.state())));
    }

    @PostMapping
    @Operation(summary = "Issue one cash bill for several shipments",
            description = "At most 50 shipments of one customer, none of them on a bill yet; with GST, all to one state and at one rate. "
                    + "Refused as a whole otherwise. Name and address default to the first shipment's sender.")
    public ApiResponse<CashBillController.BillResponse> issue(@RequestBody CombinedRequest r) {
        return ApiResponse.success(CashBillController.BillResponse.of(service.issueCombined(r.shipmentIds(),
                new CashBillService.IssueCommand(r.customerName(), r.customerAddress(), r.customerGstin(), r.gst(), r.gstPercent()))), "Bill issued");
    }
}
