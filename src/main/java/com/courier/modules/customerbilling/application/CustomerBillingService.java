package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.customerbilling.domain.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Business customer invoices and receipts. {@code COMPANY_ADMIN} only — the menu that hosts it is company-only too. */
public interface CustomerBillingService {

    List<InvoiceSummary> search(UUID customerId, InvoiceStatus status, ApprovalStatus approval, LocalDate from, LocalDate to, String search);

    InvoiceView get(UUID invoiceId);

    /** What would be billed now for a customer: count, quantity, weight and amount of unbilled bookings up to {@code asOf}. */
    default UnbilledSummary unbilled(UUID customerId, LocalDate asOf) {
        return unbilled(customerId, null, asOf);
    }

    /** Same, for bookings from {@code from} (inclusive; null = no start) to {@code asOf}. */
    UnbilledSummary unbilled(UUID customerId, LocalDate from, LocalDate asOf);

    /** Bills everything unbilled up to {@code asOf} (default today). Refused when there is nothing to bill. */
    default InvoiceView generate(UUID customerId, LocalDate asOf) {
        return generate(customerId, null, asOf);
    }

    /** Bills everything unbilled booked from {@code from} (inclusive; null = no start) to {@code asOf} (default today). */
    InvoiceView generate(UUID customerId, LocalDate from, LocalDate asOf);

    /**
     * Bills only {@code shipmentIds} (ticked on the unbilled shipments report), all of this customer. Refused as a whole when
     * any of them cannot be billed: already on an invoice, cancelled, without a rate, or outside the dates.
     */
    InvoiceView generate(UUID customerId, LocalDate from, LocalDate asOf, java.util.Set<UUID> shipmentIds);

    /** Runs the billing cycle for the caller's company now — what the daily job does for every company. */
    int runCycleNow();

    /** Receipt for any amount up to the balance; the optional proof is a URL from {@link #uploadProof}. Approved invoices only. */
    InvoiceView recordPayment(UUID invoiceId, BigDecimal amount, LocalDate paidOn, PaymentMethod method,
                              String reference, String remarks, String proofUrl, String proofName);

    /** Change status to PAID: records one receipt for the whole outstanding balance. */
    InvoiceView markPaid(UUID invoiceId, LocalDate paidOn, PaymentMethod method, String reference, String remarks,
                         String proofUrl, String proofName);

    /** Reverses one receipt (soft-deletes it), reopening the invoice towards UNPAID / PARTLY_PAID. */
    InvoiceView reversePayment(UUID invoiceId, UUID paymentId);

    /** Attaches (or replaces) the proof file of an existing receipt. */
    InvoiceView attachProof(UUID invoiceId, UUID paymentId, String proofUrl, String proofName);

    /** Stores a proof file and returns its URL, to pass into a payment / mark-paid / attach call. */
    UploadedProof uploadProof(UUID invoiceId, byte[] content, String originalName, String contentType);

    /**
     * "Create invoice": turns a proforma into the final tax invoice — its lines are brought up to date with the bookings,
     * it takes the final number chosen on Edit (else the next in the series) and is e-mailed to the customer.
     */
    InvoiceView approve(UUID invoiceId);

    /** Edits a proforma: the final number and date it will take, PO details, credit period and remarks. */
    InvoiceView updateProforma(UUID invoiceId, ProformaEdit edit);

    /** Brings a proforma's lines and totals up to date with its bookings (after a booking was edited). */
    InvoiceView refreshProforma(UUID invoiceId);

    /** The next final invoice number for an invoice date, e.g. 2026-27/DEC/105. */
    String suggestFinalNumber(LocalDate invoiceDate);

    InvoiceSettingsView settings();

    /** The caller's company as its bills print it; for any signed-in staff member issuing one (cash bills). */
    Issuer issuer();

    InvoiceSettingsView updateSettings(InvoiceSettingsView settings);

    /** Stores the company stamp printed above "Authorised Signature" (PNG, JPEG or WebP, at most 150 KB). */
    InvoiceSettingsView uploadStamp(byte[] bytes);

    /** Removes the company stamp: the invoice prints the signature space empty. */
    InvoiceSettingsView removeStamp();

    /**
     * Takes one shipment off a proforma (it was billed by mistake): it becomes unbilled again for a later invoice and the
     * proforma's totals and GST are worked out again. Proformas only; not its last shipment.
     */
    InvoiceView removeLine(UUID invoiceId, UUID lineId);

    /**
     * QA IS015 (owner: "edit booking from invoice"): changes the booking of one proforma line itself (consignee,
     * destination, weight, pieces, charges; see {@code ShipmentService#editFromInvoice}) and brings the proforma up to
     * date with it. Proformas only; the Company Admin or {@code CUSTOMER_BILLING_UPDATE}.
     */
    InvoiceView editLineBooking(UUID invoiceId, UUID lineId,
                                com.courier.modules.shipment.application.ShipmentService.InvoiceBookingEdit edit);

    /** {@code invoiceNumber} = the final number to take (blank = the next in the series when it is created). */
    record ProformaEdit(String invoiceNumber, LocalDate invoiceDate, String poNumber, LocalDate poDate, String vendorCode,
                        Integer creditDays, String remarks, String irn, String ackNo, LocalDate ackDate, String signedQr) {
        public ProformaEdit(String invoiceNumber, LocalDate invoiceDate, String poNumber, LocalDate poDate, String vendorCode,
                            Integer creditDays, String remarks) {
            this(invoiceNumber, invoiceDate, poNumber, poDate, vendorCode, creditDays, remarks, null, null, null, null);
        }
    }

    /** {@code nextInvoiceNo} applies to {@code nextInvoiceFy} (the current financial year when saved). */
    record InvoiceSettingsView(int nextInvoiceNo, String nextInvoiceFy, int defaultCreditDays, String msmeRegNo,
                               String bankAccountNo, String bankIfsc, String bankName, String bankBranch, String sacCode,
                               String serviceDescription, String terms, String nextInvoiceNumber,
                               String invoicePhone, String invoiceEmail, String invoiceWebsite, String stampDataUrl,
                               String panNumber, String gstNumber) {
        public InvoiceSettingsView(int nextInvoiceNo, String nextInvoiceFy, int defaultCreditDays, String msmeRegNo,
                                   String bankAccountNo, String bankIfsc, String bankName, String bankBranch, String sacCode,
                                   String serviceDescription, String terms, String nextInvoiceNumber) {
            this(nextInvoiceNo, nextInvoiceFy, defaultCreditDays, msmeRegNo, bankAccountNo, bankIfsc, bankName, bankBranch,
                    sacCode, serviceDescription, terms, nextInvoiceNumber, null, null, null, null, null, null);
        }
    }

    /** The company as the tax invoice prints it. */
    record Issuer(String name, String address, String gstNumber, String panNumber, String state, String stateCode,
                  String phone, String email, String website, String msmeRegNo, String bankAccountNo, String bankIfsc,
                  String bankName, String bankBranch, String sacCode, String serviceDescription, List<String> terms,
                  String stampDataUrl, String logoDataUrl) {
        public Issuer(String name, String address, String gstNumber, String panNumber, String state, String stateCode,
                      String phone, String email, String website, String msmeRegNo, String bankAccountNo, String bankIfsc,
                      String bankName, String bankBranch, String sacCode, String serviceDescription, List<String> terms) {
            this(name, address, gstNumber, panNumber, state, stateCode, phone, email, website, msmeRegNo, bankAccountNo,
                    bankIfsc, bankName, bankBranch, sacCode, serviceDescription, terms, null, null);
        }
    }

    /** Sends the approved invoice to the customer's e-mail again (after a failure, or an address fix). */
    InvoiceView resendEmail(UUID invoiceId);

    /** A short-lived signed link for a stored proof file (the plain stored URL when nothing can be signed). */
    String proofLink(String storedUrl);

    record UploadedProof(String url, String name) {
    }

    InvoiceView cancel(UUID invoiceId);

    record InvoiceSummary(CustomerInvoice invoice, String customerName, BigDecimal balance, String customerCode,
                          String customerGstNumber) {
        public InvoiceSummary(CustomerInvoice invoice, String customerName, BigDecimal balance) {
            this(invoice, customerName, balance, null, null);
        }
    }

    record InvoiceView(CustomerInvoice invoice, BigDecimal balance, CustomerInfo customer,
                       List<CustomerInvoiceLine> lines, List<CustomerInvoicePayment> payments, Issuer issuer,
                       String suggestedInvoiceNumber) {
        public InvoiceView(CustomerInvoice invoice, BigDecimal balance, CustomerInfo customer,
                           List<CustomerInvoiceLine> lines, List<CustomerInvoicePayment> payments) {
            this(invoice, balance, customer, lines, payments, null, null);
        }
    }

    record CustomerInfo(UUID id, String code, String name, String mobile, String email, String gstNumber, String billingAddress,
                        String billingState) {
        public CustomerInfo(UUID id, String code, String name, String mobile, String email, String gstNumber, String billingAddress) {
            this(id, code, name, mobile, email, gstNumber, billingAddress, null);
        }
    }

    /** {@code olderUnbilled} = unbilled bookings before the chosen start date (left out of this invoice). {@code ratePending} =
     *  bookings of the period with no rate yet, also left out until they are priced (V302). */
    record UnbilledSummary(UUID customerId, int shipments, int quantity, BigDecimal weight, BigDecimal amount, BigDecimal prepaid,
                           int olderUnbilled, int ratePending) {
    }
}
