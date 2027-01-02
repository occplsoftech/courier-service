package com.courier.modules.customerbilling.api;

import com.courier.modules.customerbilling.api.CustomerBillingDtos.CustomerInfoResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.CycleResult;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.GenerateRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.InvoiceResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.InvoiceSummaryResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.LineResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.MarkPaidRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.ProofRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.UploadProofResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.PaymentRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.PaymentResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.UnbilledResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.InvoiceSettingsDto;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.IssuerResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.NextNumberResponse;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.ProformaRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.TaxResponse;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.customerbilling.application.CustomerBillingService.InvoiceView;
import com.courier.modules.customerbilling.application.InvoiceWorkbook;
import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.shared.exception.BusinessRuleException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Business customer invoices. {@code COMPANY_ADMIN} only (enforced on the service). */
@RestController
@RequestMapping("/api/v1/customer-invoices")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Billing", description = "Business customer invoices and receipts")
public class CustomerBillingController {

    private final CustomerBillingService service;

    @GetMapping
    @Operation(summary = "List invoices", description = "Optionally by customer, status, invoice-date range and invoice number.")
    public ApiResponse<List<InvoiceSummaryResponse>> list(
            @RequestParam(required = false) UUID customerId, @RequestParam(required = false) InvoiceStatus status,
            @RequestParam(required = false) ApprovalStatus approval,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String search) {
        return ApiResponse.success(service.search(customerId, status, approval, from, to, search).stream().map(s -> {
            var i = s.invoice();
            return new InvoiceSummaryResponse(i.getId(), i.getInvoiceNumber(), i.getCustomerId(), s.customerName(),
                    i.getInvoiceDate(), i.getPeriodFrom(), i.getPeriodTo(), i.getStatus(), i.getApprovalStatus(), i.getEmailStatus(), i.getSource(),
                    i.getShipmentsCount(), i.getTotalQuantity(), i.getTotalWeight(), i.getTotalAmount(),
                    i.getPrepaidAmount(), i.getAmountPaid(), s.balance(),
                    !i.isApproved(), i.getProformaNumber(), i.getPlannedInvoiceNumber(), s.customerCode(), s.customerGstNumber(),
                    i.getSupplyState(), i.getTaxableAmount(), i.getExpenseAmount(), i.getCgstAmount(), i.getSgstAmount(),
                    i.getIgstAmount(), i.getGstAmount(), i.getRoundOff(), i.dueDate(), i.getFinalizedAt());
        }).toList());
    }

    @GetMapping("/settings")
    @Operation(summary = "Tax invoice settings", description = "Where the final invoice series continues from, the default credit "
            + "period, MSME number, bank details, SAC code and terms printed on the invoice.")
    public ApiResponse<InvoiceSettingsDto> settings() {
        return ApiResponse.success(toDto(service.settings()));
    }

    @org.springframework.web.bind.annotation.PutMapping("/settings")
    @Operation(summary = "Save the tax invoice settings", description = "`nextInvoiceNo` applies to the current financial year "
            + "and cannot be at or below a number already used.")
    public ApiResponse<InvoiceSettingsDto> saveSettings(@Valid @RequestBody InvoiceSettingsDto r) {
        return ApiResponse.success(toDto(service.updateSettings(new CustomerBillingService.InvoiceSettingsView(r.nextInvoiceNo(),
                null, r.defaultCreditDays(), r.msmeRegNo(), r.bankAccountNo(), r.bankIfsc(), r.bankName(), r.bankBranch(),
                r.sacCode(), r.serviceDescription(), r.terms(), null, r.invoicePhone(), r.invoiceEmail(), r.invoiceWebsite(),
                null, r.panNumber(), r.gstNumber()))), "Invoice settings saved");
    }

    @org.springframework.web.bind.annotation.PutMapping(value = "/settings/stamp", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload the company stamp", description = "PNG, JPEG or WebP, at most 150 KB; the type is read from "
            + "the file. Printed above \"Authorised Signature\" on proformas and tax invoices.")
    public ApiResponse<InvoiceSettingsDto> uploadStamp(@RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("The uploaded file could not be read. Please retry.");
        }
        return ApiResponse.success(toDto(service.uploadStamp(content)), "Stamp saved");
    }

    @DeleteMapping("/settings/stamp")
    @Operation(summary = "Remove the company stamp")
    public ApiResponse<InvoiceSettingsDto> removeStamp() {
        return ApiResponse.success(toDto(service.removeStamp()), "Stamp removed");
    }

    @GetMapping("/next-number")
    @Operation(summary = "The next final invoice number", description = "For an invoice date (default today), e.g. 2026-27/DEC/105.")
    public ApiResponse<NextNumberResponse> nextNumber(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(new NextNumberResponse(service.suggestFinalNumber(date)));
    }

    @org.springframework.web.bind.annotation.PutMapping("/{id}")
    @Operation(summary = "Edit a proforma invoice", description = "The final number and date it will take (FY/MON/n, matching the "
            + "date), PO number and date, vendor code, credit period, remarks, and the e-invoice IRN, Ack No., Ack Date and signed QR text. Its lines are refreshed from the bookings.")
    public ApiResponse<InvoiceResponse> updateProforma(@PathVariable UUID id, @Valid @RequestBody ProformaRequest r) {
        return ApiResponse.success(toResponse(service.updateProforma(id, new CustomerBillingService.ProformaEdit(r.invoiceNumber(),
                r.invoiceDate(), r.poNumber(), r.poDate(), r.vendorCode(), r.creditDays(), r.remarks(),
                r.irn(), r.ackNo(), r.ackDate(), r.signedQr()))), "Proforma updated");
    }

    @PostMapping("/{id}/refresh")
    @Operation(summary = "Refresh a proforma from its bookings", description = "Re-reads each booking (after it was edited) and "
            + "works out the totals and GST again. A final invoice is returned unchanged.")
    public ApiResponse<InvoiceResponse> refresh(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.refreshProforma(id)));
    }

    @DeleteMapping("/{id}/lines/{lineId}")
    @Operation(summary = "Take a shipment off a proforma", description = "The shipment becomes unbilled again (it goes on a "
            + "later invoice) and the proforma's totals and GST are worked out again. Proformas only, and not the last "
            + "shipment (cancel the proforma instead): 422 otherwise.")
    public ApiResponse<InvoiceResponse> removeLine(@PathVariable UUID id, @PathVariable UUID lineId) {
        return ApiResponse.success(toResponse(service.removeLine(id, lineId)), "Shipment removed from the proforma");
    }

    @org.springframework.web.bind.annotation.PatchMapping("/{id}/lines/{lineId}/booking")
    @Operation(summary = "Edit a proforma line's booking", description = "QA IS015: changes the booking itself (consignee, "
            + "destination pincode, weight, pieces and charge columns; null keeps a field), then brings the proforma up to "
            + "date. Charges changed need a reason and stay within the company's final-amount limits. Proformas only: 422 "
            + "for a final invoice. Company Admin or CUSTOMER_BILLING_UPDATE.")
    public ApiResponse<InvoiceResponse> editLineBooking(@PathVariable UUID id, @PathVariable UUID lineId,
                                                        @Valid @RequestBody CustomerBillingDtos.LineBookingEditRequest r) {
        CustomerBillingDtos.ChargeBreakup c = r.charges();
        var charges = c == null ? null : new com.courier.modules.shipment.application.ShipmentService.InvoiceCharges(
                c.freight(), c.docket(), c.mathadi(), c.packing(), c.fuel(), c.fov(), c.oda(), c.other());
        return ApiResponse.success(toResponse(service.editLineBooking(id, lineId,
                new com.courier.modules.shipment.application.ShipmentService.InvoiceBookingEdit(r.consignee(),
                        r.deliveryPincode(), r.weight(), r.pieces(), charges, r.reason()))), "Booking updated");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch an invoice with its lines and payments")
    public ApiResponse<InvoiceResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.get(id)));
    }

    @GetMapping("/{id}/excel")
    @Operation(summary = "Download an invoice as Excel", description = "One sheet in the company's bill format: "
            + "company, customer and bank boxes, summary of freight with GST, signatures, a row per shipment, terms. Proformas and final invoices.")
    public ResponseEntity<byte[]> excel(@PathVariable UUID id) {
        InvoiceView view = service.get(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + InvoiceWorkbook.fileName(view.invoice()) + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(InvoiceWorkbook.of(view));
    }

    @GetMapping("/unbilled")
    @Operation(summary = "What a customer has not been billed for yet",
            description = "Non-cancelled bookings from `from` (optional) to `asOf` (default today) not on a live invoice.")
    public ApiResponse<UnbilledResponse> unbilled(@RequestParam UUID customerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        var u = service.unbilled(customerId, from, asOf);
        return ApiResponse.success(new UnbilledResponse(u.customerId(), u.shipments(), u.quantity(), u.weight(), u.amount(), u.prepaid(), u.olderUnbilled(), u.ratePending()));
    }

    @PostMapping("/generate")
    @Operation(summary = "Generate an invoice now", description = "Bills every unbilled booking of the customer from `from` "
            + "(optional) to `asOf` (default today), or only `shipmentIds`. 422 when there is nothing to bill.")
    public ResponseEntity<ApiResponse<InvoiceResponse>> generate(@Valid @RequestBody GenerateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(
                toResponse(service.generate(request.customerId(), request.from(), request.asOf(), request.shipmentIds())), "Invoice generated"));
    }

    @PostMapping("/run-cycle")
    @Operation(summary = "Run the billing cycle now", description = "Does for this company what the daily job does: invoices each "
            + "active business customer whose weekly / 15-day / monthly cycle has closed. Idempotent.")
    public ApiResponse<CycleResult> runCycle() {
        return ApiResponse.success(new CycleResult(service.runCycleNow()), "Billing cycle run");
    }

    @PostMapping("/{id}/payments")
    @Operation(summary = "Record a payment", description = "Full or part payment; cannot exceed the outstanding balance.")
    public ApiResponse<InvoiceResponse> pay(@PathVariable UUID id, @Valid @RequestBody PaymentRequest r) {
        return ApiResponse.success(toResponse(service.recordPayment(id, r.amount(), r.paidOn(), r.method(), r.reference(), r.remarks(), r.proofUrl(), r.proofName())),
                "Payment recorded");
    }

    @PostMapping("/{id}/mark-paid")
    @Operation(summary = "Change status to Paid", description = "Records one receipt for the whole outstanding balance, with an optional proof file.")
    public ApiResponse<InvoiceResponse> markPaid(@PathVariable UUID id, @Valid @RequestBody MarkPaidRequest r) {
        return ApiResponse.success(toResponse(service.markPaid(id, r.paidOn(), r.method(), r.reference(), r.remarks(), r.proofUrl(), r.proofName())),
                "Invoice marked as paid");
    }

    @DeleteMapping("/{id}/payments/{paymentId}")
    @Operation(summary = "Reverse a payment", description = "Removes one receipt and reopens the invoice (Unpaid / Partly paid).")
    public ApiResponse<InvoiceResponse> reversePayment(@PathVariable UUID id, @PathVariable UUID paymentId) {
        return ApiResponse.success(toResponse(service.reversePayment(id, paymentId)), "Payment reversed");
    }

    @PostMapping("/{id}/payments/{paymentId}/proof")
    @Operation(summary = "Attach proof to a payment", description = "`proofUrl` comes from upload-proof.")
    public ApiResponse<InvoiceResponse> attachProof(@PathVariable UUID id, @PathVariable UUID paymentId, @Valid @RequestBody ProofRequest r) {
        return ApiResponse.success(toResponse(service.attachProof(id, paymentId, r.proofUrl(), r.proofName())), "Proof attached");
    }

    @PostMapping(value = "/{id}/upload-proof", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a proof file", description = "Image or PDF up to 10 MB (bank slip, UPI screenshot, cheque photo). Returns the "
            + "URL to pass as `proofUrl` when recording a payment, marking paid, or attaching proof.")
    public ApiResponse<UploadProofResponse> uploadProof(@PathVariable UUID id, @RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("The uploaded file could not be read. Please retry.");
        }
        var up = service.uploadProof(id, content, file.getOriginalFilename(), file.getContentType());
        return ApiResponse.success(new UploadProofResponse(up.url(), up.name()), "File uploaded");
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Create the final invoice from a proforma", description = "Refreshes the lines from the bookings, gives "
            + "the final number chosen on Edit (else the next in the series) and (when switched on in Company Settings) e-mails the invoice to the business customer. "
            + "A mail failure does not undo it; see emailStatus / emailError and use resend-email.")
    public ApiResponse<InvoiceResponse> approve(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.approve(id)), "Final invoice created");
    }

    @PostMapping("/{id}/resend-email")
    @Operation(summary = "E-mail the invoice again", description = "Approved invoices only.")
    public ApiResponse<InvoiceResponse> resendEmail(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.resendEmail(id)), "Invoice e-mail attempted");
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an invoice", description = "Only when no payment is recorded. Its bookings become billable again.")
    public ApiResponse<InvoiceResponse> cancel(@PathVariable UUID id) {
        return ApiResponse.success(toResponse(service.cancel(id)), "Invoice cancelled");
    }

    private InvoiceResponse toResponse(InvoiceView v) {
        var i = v.invoice();
        var c = v.customer();
        return new InvoiceResponse(i.getId(), i.getInvoiceNumber(), i.getInvoiceDate(), i.getPeriodFrom(), i.getPeriodTo(),
                i.getStatus(), i.getApprovalStatus(), i.getApprovedAt(), i.getEmailStatus(), i.getEmailTo(), i.getEmailSentAt(), i.getEmailError(),
                i.getSource(), i.getBillingFrequency().name(), i.getShipmentsCount(), i.getTotalQuantity(),
                i.getTotalWeight(), i.getGstAmount(), i.getTotalAmount(), i.getPrepaidAmount(), i.getAmountPaid(), v.balance(),
                new CustomerInfoResponse(c.id(), c.code(), c.name(), c.mobile(), c.email(), c.gstNumber(), c.billingAddress(), c.billingState()),
                v.lines().stream().map(l -> new LineResponse(l.getId(), l.getShipmentId(), l.getShipmentNumber(), l.getBookingDate(),
                        l.getConsignee(), l.getDestinationPincode(), l.getQuantity(), l.getActualWeight(), l.getPaymentMode(),
                        l.isPrepaid(), l.getGstAmount(), l.getExpenseAmount(), l.getExpenseNote(), l.getAmount(),
                        l.getDestinationCity(), l.getMode(), l.getTaxableAmount(), l.getFreightCharge() == null ? null
                        : new CustomerBillingDtos.ChargeBreakup(l.getFreightCharge(), l.getDocketCharge(), l.getMathadiCharge(),
                                l.getPackingCharge(), l.getFuelCharge(), l.getFovCharge(), l.getOdaCharge(), l.getOtherCharge()),
                        l.getOriginCity()))
                        .toList(),
                v.payments().stream().map(p -> new PaymentResponse(p.getId(), p.getAmount(), p.getPaidOn(), p.getMethod(),
                        p.getReference(), p.getRemarks(), p.getProofName(), service.proofLink(p.getProofUrl()), p.getCreatedAt())).toList(),
                i.getCreatedAt(), i.getVersion(), i.getRemarks(),
                !i.isApproved(), i.getProformaNumber(), i.getPlannedInvoiceNumber(), v.suggestedInvoiceNumber(),
                i.getSeriesFy(), i.getSeriesNo(), i.getFinalizedAt(), i.getPoNumber(), i.getPoDate(), i.getVendorCode(),
                i.getCreditDays(), i.dueDate(),
                new TaxResponse(i.getTaxableAmount(), i.getExpenseAmount(), i.getGstPercent(),
                        i.getIgstAmount() == null || i.getIgstAmount().signum() == 0,
                        i.getCgstAmount(), i.getSgstAmount(), i.getIgstAmount(), i.getGstAmount(), i.getRoundOff(),
                        i.getTotalAmount(), i.getSupplyState(), i.getSupplyStateCode()),
                v.issuer() == null ? null : toIssuer(v.issuer()),
                i.getIrn(), i.getAckNo(), i.getAckDate(), i.getSignedQr());
    }

    private static IssuerResponse toIssuer(CustomerBillingService.Issuer s) {
        return new IssuerResponse(s.name(), s.address(), s.gstNumber(), s.panNumber(), s.state(), s.stateCode(), s.phone(),
                s.email(), s.website(), s.msmeRegNo(), s.bankAccountNo(), s.bankIfsc(), s.bankName(), s.bankBranch(), s.sacCode(),
                s.serviceDescription(), s.terms(), s.stampDataUrl());
    }

    private static InvoiceSettingsDto toDto(CustomerBillingService.InvoiceSettingsView s) {
        return new InvoiceSettingsDto(s.nextInvoiceNo(), s.nextInvoiceFy(), s.defaultCreditDays(), s.msmeRegNo(), s.bankAccountNo(),
                s.bankIfsc(), s.bankName(), s.bankBranch(), s.sacCode(), s.serviceDescription(), s.terms(), s.nextInvoiceNumber(),
                s.invoicePhone(), s.invoiceEmail(), s.invoiceWebsite(), s.stampDataUrl(), s.panNumber(), s.gstNumber());
    }
}
