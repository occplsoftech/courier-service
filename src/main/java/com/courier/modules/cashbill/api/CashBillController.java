package com.courier.modules.cashbill.api;

import com.courier.modules.cashbill.application.CashBillService;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillShipment;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/cash-bill")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Cash Bills", description = "GST bill of a cash (Paid) booking without a business customer")
public class CashBillController {

    private final CashBillService service;

    public record IssueRequest(String customerName, String customerAddress, String customerGstin, Boolean gst,
                               BigDecimal gstPercent) {
    }

    public record CancelRequest(String reason) {
    }

    /** The company as the bill prints it (its bank details stay with the business customer invoice). */
    public record IssuerResponse(String name, String address, String gstNumber, String panNumber, String state, String stateCode,
                                 String phone, String email, String website, String sacCode, String serviceDescription,
                                 String stampDataUrl) {
        static IssuerResponse of(CustomerBillingService.Issuer i) {
            return new IssuerResponse(i.name(), i.address(), i.gstNumber(), i.panNumber(), i.state(), i.stateCode(), i.phone(),
                    i.email(), i.website(), i.sacCode(), i.serviceDescription(), i.stampDataUrl());
        }
    }

    /** A shipment on the bill, as billed; {@code amount} is without GST. */
    public record BillShipment(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String fromCity, String toCity,
                               String receiverName, int numberOfPackages, BigDecimal chargeableWeight, BigDecimal amount) {
        static BillShipment of(CashBillShipment l) {
            return new BillShipment(l.getShipmentId(), l.getShipmentNumber(), l.getBookingDate(), l.getFromCity(), l.getToCity(),
                    l.getReceiverName(), l.getNumberOfPackages(), l.getChargeableWeight(), l.getAmount());
        }
    }

    /** {@code shipmentNumber}: the first shipment's; all of them are in {@code shipments}. */
    public record BillResponse(UUID id, String billNumber, LocalDate billDate, String shipmentNumber, String customerName,
                               String customerAddress, String customerMobile, String customerGstin, String supplyStateCode,
                               String supplyState, List<CashBillService.BillLine> lines, BigDecimal taxableAmount,
                               BigDecimal nonTaxableAmount, BigDecimal gstPercent, BigDecimal cgstAmount, BigDecimal sgstAmount,
                               BigDecimal igstAmount, BigDecimal roundOff, BigDecimal totalAmount, IssuerResponse issuer,
                               String changed, List<BillShipment> shipments) {
        static BillResponse of(CashBillService.View v) {
            CashBill b = v.bill();
            return new BillResponse(b.getId(), b.getBillNumber(), b.getBillDate(), b.getShipmentNumber(), b.getCustomerName(),
                    b.getCustomerAddress(), b.getCustomerMobile(), b.getCustomerGstin(), b.getSupplyStateCode(),
                    b.getSupplyState(), v.lines(), b.getTaxableAmount(), b.getNonTaxableAmount(), b.getGstPercent(),
                    b.getCgstAmount(), b.getSgstAmount(), b.getIgstAmount(), b.getRoundOff(), b.getTotalAmount(),
                    IssuerResponse.of(v.issuer()), v.changed(),
                    v.shipments().stream().map(BillShipment::of).toList());
        }
    }

    public record StateResponse(BillResponse bill, String notAllowed, String customerName, String customerAddress,
                                String customerMobile, BigDecimal taxableAmount, BigDecimal gstAmount, BigDecimal totalAmount,
                                boolean gstCharged, CashBillService.GstType gstType, BigDecimal gstPercent, String destinationState,
                                BigDecimal nonTaxableAmount, BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount,
                                BigDecimal roundOff, BigDecimal bookedTotal) {
        static StateResponse of(CashBillService.State s) {
            return new StateResponse(s.current() == null ? null : BillResponse.of(s.current()), s.notAllowed(),
                    s.customerName(), s.customerAddress(), s.customerMobile(), s.taxable(), s.gst(), s.total(),
                    s.gstCharged(), s.gstType(), s.gstPercent(), s.destinationState(), s.nonTaxable(), s.cgst(), s.sgst(), s.igst(),
                    s.roundOff(), s.bookedTotal());
        }
    }

    @GetMapping
    @Operation(summary = "The cash bill a shipment is on, or what one would show",
            description = "Company admin, branch manager or booking operator. `bill` is null until one is issued; `notAllowed` says why "
                    + "none can be. `bill.changed` is set when the booking changed after the bill was issued. The amounts are for the "
                    + "asked `gst` (left out: as charged at booking) and "
                    + "`gstPercent` (left out: the company's rate).")
    public ApiResponse<StateResponse> get(@PathVariable UUID shipmentId, @RequestParam(required = false) Boolean gst,
                                          @RequestParam(required = false) BigDecimal gstPercent) {
        return ApiResponse.success(StateResponse.of(service.state(shipmentId, gst, gstPercent)));
    }

    @PostMapping
    @Operation(summary = "Issue the cash bill",
            description = "Dated today, numbered CB/<FY>/<nnnn>. The total is what was charged at booking plus later additional charges. "
                    + "Name and address default to the sender's; the GSTIN is optional. "
                    + "`gst: true` on a booking charged without GST adds it on top at the company's rate, on the bill only. "
                    + "Returns the existing bill when the shipment already has one.")
    public ApiResponse<BillResponse> issue(@PathVariable UUID shipmentId, @RequestBody(required = false) IssueRequest r) {
        return ApiResponse.success(BillResponse.of(service.issue(shipmentId, r == null
                ? new CashBillService.IssueCommand(null, null, null, null, null)
                : new CashBillService.IssueCommand(r.customerName(), r.customerAddress(), r.customerGstin(),
                        r.gst(), r.gstPercent()))), "Bill issued");
    }

    @PostMapping("/cancel")
    @Operation(summary = "Cancel the cash bill", description = "Company admin only, with a reason. The number is not used again. "
            + "A bill for several shipments is cancelled for all of them.")
    public ApiResponse<Void> cancel(@PathVariable UUID shipmentId, @RequestBody(required = false) CancelRequest r) {
        service.cancel(shipmentId, r == null ? null : r.reason());
        return ApiResponse.success("Bill cancelled");
    }
}
