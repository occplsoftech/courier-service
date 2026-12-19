package com.courier.modules.customerbilling.application;

import com.courier.modules.communication.application.provider.EmailProvider;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customerbilling.domain.BookingSummaryEmailLog;
import com.courier.modules.customerbilling.domain.BookingSummaryEmailLogRepository;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The nightly booking summary e-mail: every business customer who booked in the window gets one e-mail listing those
 * shipments — AWB, booked at, consignee, destination, pieces, service and status. Deliberately no rate and no weight.
 * A customer without an e-mail address, or with e-mail notifications switched off, gets nothing. Sent as the company
 * (its e-mail channel identity), through the platform's {@link EmailProvider}.
 *
 * <p>No {@code @PreAuthorize}: called only from {@link BookingSummaryEmailJob} on a scheduler thread, never from a
 * controller. Each company runs inside {@link CompanyContext#runAs}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingSummaryEmailService {

    static final int MAX_ATTEMPTS = 3;
    private static final int MAX_ROWS = 500;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private final ShipmentRepository shipments;
    private final CustomerRepository customers;
    private final ServiceTypeRepository serviceTypes;
    private final BookingSummaryEmailLogRepository logs;
    private final EmailProvider emailProvider;
    private final InvoiceEmailSender companyIdentity;
    private final com.courier.modules.company.domain.CompanySettingsRepository companySettings;

    @Value("${app.booking-summary-email.zone:Asia/Kolkata}")
    private String zone = "Asia/Kolkata";

    @PersistenceContext
    private EntityManager em;

    /**
     * Sends the summaries for bookings created in [from, to), recorded against {@code reportDate}.
     *
     * @return how many sends were attempted (customers already sent, or out of attempts, don't count)
     */
    public int sendFor(LocalDate reportDate, Instant from, Instant to) {
        int attempted = 0;
        for (UUID companyId : companiesWithBusinessBookings(from, to)) {
            try {
                attempted += CompanyContext.runAs(companyId, () -> processCompany(companyId, reportDate, from, to));
            } catch (RuntimeException e) {
                log.error("Booking summary e-mail: unexpected failure for company {} on {}", companyId, reportDate, e);
            }
        }
        return attempted;
    }

    @SuppressWarnings("unchecked")
    List<UUID> companiesWithBusinessBookings(Instant from, Instant to) {
        List<Object> rows = em.createNativeQuery("SELECT DISTINCT company_id FROM shipments WHERE deleted = 0"
                        + " AND business_customer_id IS NOT NULL AND created_at >= :f AND created_at < :t")
                .setParameter("f", java.sql.Timestamp.from(from)).setParameter("t", java.sql.Timestamp.from(to))
                .getResultList();
        return rows.stream().map(r -> TimeOrderedUuid.fromBytes((byte[]) r)).toList();
    }

    int processCompany(UUID companyId, LocalDate reportDate, Instant from, Instant to) {
        var settings = companySettings.findByCompanyId(companyId).orElse(null);
        if (settings != null && !settings.isBookingSummaryEmailEnabled()) {
            return 0; // Company Settings → Notification: switched off for this company
        }
        List<String> cc = ccOf(settings);
        Map<UUID, List<Shipment>> byCustomer = shipments
                .findBusinessBookingsCreatedBetween(companyId, from, to, ShipmentStatus.CANCELLED).stream()
                .collect(Collectors.groupingBy(Shipment::getBusinessCustomerId, LinkedHashMap::new, Collectors.toList()));
        if (byCustomer.isEmpty()) {
            return 0;
        }
        Map<UUID, String> services = serviceTypes.findAll(MasterDataSpecifications.matching(
                        MasterDataCriteria.none().withCompanyId(companyId))).stream()
                .collect(Collectors.toMap(ServiceType::getId, ServiceType::getName, (a, b) -> a));
        EmailProvider.EmailIdentity identity = null;
        Logo logo = null;
        int attempted = 0;
        for (Map.Entry<UUID, List<Shipment>> e : byCustomer.entrySet()) {
            Customer customer = customers.findByIdWithinCompany(e.getKey(), companyId).orElse(null);
            if (customer == null || !customer.isEmailEnabled() || customer.getEmail() == null
                    || customer.getEmail().isBlank()) {
                continue;
            }
            BookingSummaryEmailLog row = claim(companyId, customer.getId(), reportDate, customer.getEmail().trim());
            if (row == null) {
                continue;
            }
            if (identity == null) {
                identity = companyIdentity.identity(companyId);
                logo = logo(companyId);
            }
            send(row, identity, logo, customer, e.getValue(), services, from, to, reportDate, cc);
            attempted++;
        }
        return attempted;
    }

    /** What "Send now" sent. */
    public record SendNowResult(String to, String subject, int bookings, LocalDate day) {
    }

    private static final java.util.regex.Pattern EMAIL =
            java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /**
     * Sends one business customer's daily booking e-mail now — the same subject, logo, table and closing as the nightly
     * run — for the day's window (23:30 the day before → 23:30 on {@code day}, or now when that is earlier). Goes to
     * {@code to} when given (e.g. the admin's own inbox, to see it), else to the customer's address. Not recorded in the
     * nightly ledger, so tonight's e-mail still goes out. Refused when the customer booked nothing in that window.
     */
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('" + com.courier.shared.security.Roles.COMPANY_ADMIN + "')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public SendNowResult sendNow(UUID customerId, String to, LocalDate day) {
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new com.courier.shared.exception.BusinessRuleException(
                "No company is bound to this request."));
        Customer customer = customers.findByIdWithinCompany(customerId, companyId)
                .orElseThrow(() -> new com.courier.shared.exception.ResourceNotFoundException("Customer", customerId));
        String recipient = to != null && !to.isBlank() ? to.trim() : customer.getEmail() == null ? "" : customer.getEmail().trim();
        if (!EMAIL.matcher(recipient).matches()) {
            throw new com.courier.shared.exception.BusinessRuleException(recipient.isEmpty()
                    ? "This customer has no e-mail address. Type one to send to."
                    : "\"" + recipient + "\" is not an e-mail address.");
        }
        ZoneId z = ZoneId.of(zone);
        LocalDate d = day != null ? day : LocalDate.now(z);
        Instant from = d.minusDays(1).atTime(BookingSummaryEmailJob.CUTOFF).atZone(z).toInstant();
        Instant end = d.atTime(BookingSummaryEmailJob.CUTOFF).atZone(z).toInstant();
        Instant now = Instant.now();
        Instant until = end.isAfter(now) ? now : end;
        List<Shipment> list = shipments.findBusinessBookingsCreatedBetween(companyId, from, until, ShipmentStatus.CANCELLED).stream()
                .filter(s -> customerId.equals(s.getBusinessCustomerId())).toList();
        if (list.isEmpty()) {
            throw new com.courier.shared.exception.BusinessRuleException("%s booked nothing between %s and %s. Pick a day with bookings."
                    .formatted(customer.displayName(), WHEN.format(from.atZone(z)), WHEN.format(until.atZone(z))));
        }
        Map<UUID, String> services = serviceTypes.findAll(MasterDataSpecifications.matching(
                        MasterDataCriteria.none().withCompanyId(companyId))).stream()
                .collect(Collectors.toMap(ServiceType::getId, ServiceType::getName, (a, b) -> a));
        EmailProvider.EmailIdentity identity = companyIdentity.identity(companyId);
        Logo logo = logo(companyId);
        List<String> cc = ccOf(companySettings.findByCompanyId(companyId).orElse(null));
        String subject = subject(d, list.size());
        List<EmailProvider.InlineImage> images = logo == null || logo.inline() == null ? List.of() : List.of(logo.inline());
        try {
            emailProvider.send(new EmailProvider.EmailMessage(recipient, subject,
                    html(identity.fromName(), logo == null ? null : logo.src(), customer.displayName(), list, services, from, until),
                    images, cc, List.of(xlsx(list, services, d))), identity);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Booking summary 'send now' failed: company={} customer={} to={} — {}", companyId, customerId, recipient, message);
            throw new com.courier.shared.exception.BusinessRuleException("The e-mail could not be sent: " + message);
        }
        log.info("Booking summary sent now: company={} customer={} to={} bookings={}", companyId, customerId, recipient, list.size());
        return new SendNowResult(recipient, subject, list.size(), d);
    }

    /** The row to retry, a fresh one, or null when this customer is already done for the day or out of attempts. */
    private BookingSummaryEmailLog claim(UUID companyId, UUID customerId, LocalDate reportDate, String email) {
        BookingSummaryEmailLog existing = logs
                .findByCompanyIdAndCustomerIdAndReportDate(companyId, customerId, reportDate).orElse(null);
        if (existing != null) {
            return existing.isSent() || existing.getAttemptCount() >= MAX_ATTEMPTS ? null : existing;
        }
        BookingSummaryEmailLog fresh = new BookingSummaryEmailLog();
        fresh.setCompanyId(companyId);
        fresh.setCustomerId(customerId);
        fresh.setReportDate(reportDate);
        fresh.setRecipient(email);
        try {
            return logs.saveAndFlush(fresh);
        } catch (DataIntegrityViolationException e) {
            return null; // another node or tick inserted it between the lookup and here
        }
    }

    private void send(BookingSummaryEmailLog row, EmailProvider.EmailIdentity identity, Logo logo, Customer customer,
                      List<Shipment> list, Map<UUID, String> services, Instant from, Instant to, LocalDate reportDate,
                      List<String> cc) {
        row.setRecipient(customer.getEmail().trim());
        row.setBookingCount(list.size());
        try {
            String subject = subject(reportDate, list.size());
            List<EmailProvider.InlineImage> images = logo == null || logo.inline() == null ? List.of() : List.of(logo.inline());
            emailProvider.send(new EmailProvider.EmailMessage(row.getRecipient(), subject,
                    html(identity.fromName(), logo == null ? null : logo.src(), customer.displayName(), list, services, from, to),
                    images, cc, List.of(xlsx(list, services, reportDate))), identity);
            row.setStatus(BookingSummaryEmailLog.SENT);
            row.setErrorMessage(null);
            row.setSentAt(Instant.now());
        } catch (RuntimeException e) {
            row.setStatus(BookingSummaryEmailLog.FAILED);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            row.setErrorMessage(message.length() > 1000 ? message.substring(0, 1000) : message);
            log.warn("Booking summary e-mail failed: company={} customer={} day={} attempt={} — {}", row.getCompanyId(),
                    row.getCustomerId(), reportDate, row.getAttemptCount() + 1, message);
        }
        row.setAttemptCount(row.getAttemptCount() + 1);
        row.setLastAttemptAt(Instant.now());
        logs.save(row);
    }

    /** Company Settings → Notification's Cc addresses (comma-separated), or none. */
    static List<String> ccOf(com.courier.modules.company.domain.CompanySettings settings) {
        String raw = settings == null ? null : settings.getBookingSummaryEmailCc();
        if (raw == null || raw.isBlank()) return List.of();
        return java.util.Arrays.stream(raw.split(",")).map(String::trim).filter(a -> !a.isEmpty()).toList();
    }

    /** "Your booking details dated: 28 Nov 2026 - 4 shipments". */
    static String subject(LocalDate day, int count) {
        return "Your booking details dated: %s - %d shipment%s".formatted(day.format(DAY), count, count == 1 ? "" : "s");
    }

    /**
     * A plain HTML e-mail: the company logo on top (when it has one), a greeting, the window, and one row per booking —
     * AWB, consignee, destination city, pieces, service, forwarding number (the .xlsx has the same). No rate, no weight, no booking time, no pincode, no status.
     *
     * @param logoSrc {@code cid:…} for a logo sent inside the e-mail, an https link, or null for no logo
     */
    String html(String company, String logoSrc, String customerName, List<Shipment> list, Map<UUID, String> services,
                Instant from, Instant to) {
        ZoneId z = ZoneId.of(zone);
        String cell = "padding:6px 8px;border-bottom:1px solid #e5e7eb;text-align:left;vertical-align:top";
        StringBuilder rows = new StringBuilder();
        int i = 0;
        for (Shipment s : list) {
            if (i >= MAX_ROWS) {
                rows.append("<tr><td colspan=\"7\" style=\"").append(cell).append("\">… and ").append(list.size() - MAX_ROWS)
                        .append(" more.</td></tr>");
                break;
            }
            i++;
            rows.append("<tr>")
                    .append(td(cell, String.valueOf(i)))
                    .append(td(cell, awb(s)))
                    .append(td(cell, nz(s.getReceiverName())))
                    .append(td(cell, nz(s.getToCity())))
                    .append(td(cell, s.getNumberOfPackages() == null ? "" : String.valueOf(s.getNumberOfPackages())))
                    .append(td(cell, nz(services.get(s.getServiceTypeId()))))
                    .append(td(cell, forwardingNo(s)))
                    .append("</tr>");
        }
        String head = "padding:6px 8px;background:#f3f4f6;border-bottom:1px solid #d1d5db;text-align:left;font-weight:600";
        String header = COLUMNS.stream()
                .map(h -> "<th style=\"" + head + "\">" + esc(h) + "</th>").collect(Collectors.joining());
        String team = company == null || company.isBlank() ? "" : company;
        String logoHtml = logoSrc == null ? "" : "<p style=\"margin:0 0 16px\"><img src=\"" + esc(logoSrc) + "\" alt=\""
                + esc(team) + "\" style=\"max-height:60px;max-width:240px;display:block\"></p>";
        return "<!doctype html><html><body style=\"font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#111827\">"
                + logoHtml
                + "<p>Dear " + esc(customerName == null || customerName.isBlank() ? "Customer" : customerName) + ",</p>"
                + "<p>Here are the " + list.size() + " shipment" + (list.size() == 1 ? "" : "s") + " booked for you between <b>"
                + esc(WHEN.format(from.atZone(z))) + "</b> and <b>" + esc(WHEN.format(to.atZone(z))) + "</b>.</p>"
                + "<table cellspacing=\"0\" cellpadding=\"0\" style=\"border-collapse:collapse;font-size:13px\"><thead><tr>"
                + header + "</tr></thead><tbody>" + rows + "</tbody></table>"
                + "<p style=\"color:#6b7280;font-size:12px\">The full list is attached as an Excel file.</p>"
                + "<p style=\"margin-top:16px\">Thanks,<br>Team " + esc(team) + "</p>"
                + "<p style=\"color:#6b7280;font-size:12px\">This is an automatic daily summary of your bookings.</p>"
                + "</body></html>";
    }

    /** The company logo for the e-mail: an uploaded one goes inside the e-mail (Gmail does not show data: images). */
    record Logo(String src, EmailProvider.InlineImage inline) {
    }

    static final String LOGO_CID = "company-logo";

    /** The uploaded logo (Settings → Company Logo), else the logo link on the company record, else none. */
    @SuppressWarnings("unchecked")
    Logo logo(UUID companyId) {
        try {
            List<Object[]> rows = em.createNativeQuery("SELECT logo_data_url, logo FROM companies WHERE company_id = :c")
                    .setParameter("c", TimeOrderedUuid.toBytes(companyId)).getResultList();
            if (rows.isEmpty()) return null;
            return logoFrom((String) rows.get(0)[0], (String) rows.get(0)[1]);
        } catch (RuntimeException e) {
            log.debug("Booking summary e-mail: no company logo for {}: {}", companyId, e.getMessage());
            return null;
        }
    }

    static Logo logoFrom(String dataUrl, String link) {
        if (dataUrl != null && dataUrl.startsWith("data:")) {
            int comma = dataUrl.indexOf(',');
            String meta = comma < 0 ? "" : dataUrl.substring(5, comma);          // image/png;base64
            if (comma > 0 && meta.endsWith(";base64")) {
                try {
                    byte[] bytes = java.util.Base64.getDecoder().decode(dataUrl.substring(comma + 1));
                    String type = meta.substring(0, meta.length() - ";base64".length());
                    return new Logo("cid:" + LOGO_CID, new EmailProvider.InlineImage(LOGO_CID, bytes, type));
                } catch (IllegalArgumentException ignored) {
                    // a broken upload: fall through to the link
                }
            }
        }
        if (link != null && (link.startsWith("https://") || link.startsWith("http://"))) {
            return new Logo(link, null);
        }
        return null;
    }

    /** The e-mail's table and the attached sheet share these columns. */
    static final List<String> COLUMNS = List.of("#", "Shipment No.", "Consignee", "Destination", "Pieces", "Service", "Forwarding No.");

    /** The forwarding number: the co-loader's own number given at outscan, else the courier partner's AWB; blank before. */
    static String forwardingNo(Shipment s) {
        if (s.getForwarderNumber() != null && !s.getForwarderNumber().isBlank()) return s.getForwarderNumber().trim();
        return s.getForwardAwb() == null ? "" : s.getForwardAwb().trim();
    }

    static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter FILE_DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH);

    /** The day's bookings as an Excel sheet (every row, no 500 cap): the same columns as the e-mail's table. */
    static EmailProvider.Attachment xlsx(List<Shipment> list, Map<UUID, String> services, LocalDate day) {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Bookings");
            var bold = wb.createFont();
            bold.setBold(true);
            var headStyle = wb.createCellStyle();
            headStyle.setFont(bold);
            var head = sheet.createRow(0);
            for (int c = 0; c < COLUMNS.size(); c++) {
                var cell = head.createCell(c);
                cell.setCellValue(COLUMNS.get(c));
                cell.setCellStyle(headStyle);
            }
            int r = 1;
            for (Shipment s : list) {
                var row = sheet.createRow(r);
                row.createCell(0).setCellValue(r);
                row.createCell(1).setCellValue(awb(s));
                row.createCell(2).setCellValue(nz(s.getReceiverName()));
                row.createCell(3).setCellValue(nz(s.getToCity()));
                if (s.getNumberOfPackages() != null) row.createCell(4).setCellValue(s.getNumberOfPackages());
                row.createCell(5).setCellValue(nz(services.get(s.getServiceTypeId())));
                row.createCell(6).setCellValue(forwardingNo(s));
                r++;
            }
            for (int c = 0; c < COLUMNS.size(); c++) sheet.setColumnWidth(c, c == 0 ? 6 * 256 : 20 * 256);
            sheet.createFreezePane(0, 1);
            wb.write(out);
            return new EmailProvider.Attachment("Bookings-" + day.format(FILE_DAY) + ".xlsx", out.toByteArray(), XLSX_TYPE);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not build the bookings sheet: " + e.getMessage(), e);
        }
    }

    /** The number shown to the client: the shipment number, else the tracking number. */
    static String awb(Shipment s) {
        return s.getShipmentNumber() != null && !s.getShipmentNumber().isBlank() ? s.getShipmentNumber() : nz(s.getTrackingNumber());
    }

    private static String td(String style, String value) {
        return "<td style=\"" + style + "\">" + esc(value) + "</td>";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
