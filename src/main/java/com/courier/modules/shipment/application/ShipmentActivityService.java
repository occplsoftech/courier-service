package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Everything that happened to one shipment, oldest first, for the Activity list on the shipment page (owner,
 * 2026-12-02: "store every shipment related activity … every step related to that shipment").
 *
 * <p>Nothing is copied into a new table: every step is already stored where it happens, and this reads them together —
 * the status history (booking, manifest, dispatch, in-scan, DRS, delivery, returns), the audit log of the shipment
 * (edits, payment-mode and rate changes, documents, photos, POD files, forwarding), hub out-scans, hub exceptions,
 * payments, wallet entries, the e-way bill, POD checks, messages sent, follow-ups, tickets, SLA breaches, the pickup
 * request, the customer invoice, and failed-delivery entries the server refused. So shipments booked before this screen existed have their activity too.
 *
 * <p>Staff only: a customer or a delivery person never sees it (user names, charges and internal remarks).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentActivityService {

    private static final String STAFF = "isAuthenticated() and !hasAnyRole('CUSTOMER', 'DELIVERY_PERSON')";

    /** A user's name as people know it. */
    private static String plainName(String alias) {
        return "COALESCE(NULLIF(" + alias + ".display_name, ''), NULLIF(TRIM(CONCAT_WS(' ', " + alias + ".first_name, "
                + alias + ".last_name)), ''), " + alias + ".email)";
    }

    /** The user as "&lt;hex id&gt;|&lt;name&gt;": {@link #withUsers} then turns it into the name and the user's details. */
    private static String name(String alias) {
        return "CONCAT(HEX(" + alias + ".id), '|', COALESCE(" + plainName(alias) + ", ''))";
    }

    /**
     * One step. {@code kind}: BOOKING, MOVEMENT, DELIVERY, EDIT, PAYMENT, WALLET, DOCUMENT, EWAY_BILL, POD, MESSAGE,
     * EXCEPTION, TICKET, FOLLOW_UP, BILLING, PICKUP, FORWARDING; {@code reference}: the manifest, DRS, invoice, ticket…
     * number the step belongs to.
     */
    public record Activity(Instant at, String kind, String title, String details, String user, String branch,
                           String reference, String vehicle, UserDetails userDetails, String device) {
        Activity(Instant at, String kind, String title, String details, String user, String branch, String reference,
                 String vehicle) {
            this(at, kind, title, details, user, branch, reference, vehicle, null, null);
        }

        Activity with(String user, UserDetails userDetails, String device) {
            return new Activity(at, kind, title, details, user, branch, reference, vehicle, userDetails, device);
        }
    }

    /**
     * Who did a step: their employee code, roles, home branch, designation, mobile and e-mail (as on their user record
     * now). {@code device} on the step: where it was done from (web browser or app, and IP), when the audit log has it.
     */
    public record UserDetails(String name, String employeeCode, String roles, String designation, String branch,
                              String mobile, String email) {
    }

    /** One audit entry's who / where-from, to put on the history line of the same step. */
    private record Origin(Instant at, String userHex, String device) {
    }

    /** Audit actions whose step the status history already shows (the history line has the branch and manifest). */
    private static final Set<String> SHOWN_BY_HISTORY = Set.of("SHIPMENT_BOOKED", "SHIPMENT_CANCELLED", "SHIPMENT_IN_SCANNED",
            "SHIPMENT_DELIVERED", "SHIPMENT_RETURNED", "SHIPMENT_FORWARDED", "SHIPMENT_STATUS_OVERRIDDEN",
            "SHIPMENT_DELIVERY_FAILED", "SHIPMENT_DELIVERY_UNDONE", "SHIPMENT_DELIVERY_CHOICE", "SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED", "HUB_OUT_SCANNED",
            "SHIPMENT_OUT_SCANNED");

    /** History remarks that only repeat the step's title. */
    private static final Set<String> GENERIC_REMARKS = Set.of("shipment booked", "added to manifest", "manifest dispatched",
            "in scan", "drs", "drs (local delivery from the booking branch)");

    private static final Map<String, String> STATUS_TITLES = Map.ofEntries(
            Map.entry("BOOKED", "Booked"), Map.entry("READY_FOR_MANIFEST", "Ready for manifest"),
            Map.entry("MANIFEST_CREATED", "Added to manifest"), Map.entry("DISPATCHED", "Dispatched"),
            Map.entry("IN_TRANSIT", "In transit"), Map.entry("IN_SCAN", "Received (in-scan)"),
            Map.entry("OUT_FOR_DELIVERY", "Out for delivery"), Map.entry("DELIVERED", "Delivered"),
            Map.entry("UNDELIVERED", "Delivery attempt failed"), Map.entry("CANCELLED", "Cancelled"),
            Map.entry("RETURNED", "Returned"), Map.entry("RTO", "Return to origin"), Map.entry("FORWARDED", "Forwarded"),
            Map.entry("PICKED_UP", "Picked up"));

    private static final Map<String, String> AUDIT_TITLES = Map.ofEntries(
            Map.entry("SHIPMENT_UPDATED", "Edited"), Map.entry("SHIPMENT_DOCUMENT_UPLOADED", "Document added"),
            Map.entry("SHIPMENT_IMAGE_UPLOADED", "Photo added"), Map.entry("SHIPMENT_POD_UPLOADED", "POD file uploaded"),
            Map.entry("SHIPMENT_FORWARD_FAILED", "Forwarding failed"), Map.entry("SHIPMENT_BUS_CROSSING_SET", "Bus crossing set"),
            Map.entry("SHIPMENT_DELIVERED_WITHOUT_POD", "Closed as delivered without POD (office)"),
            Map.entry("SHIPMENT_POD_ADDED", "POD added (admin)"), Map.entry("SHIPMENT_POD_REMOVED", "POD removed (admin)"),
            Map.entry("CROSSING_CREATED", "Crossing added"), Map.entry("SHIPMENT_PAYMENT_RECEIVED", "Payment received"));

    /** Audit detail keys as people read them; the rest (ids, the shipment's own number) are left out. */
    private static final Map<String, String> DETAIL_LABELS = Map.ofEntries(
            Map.entry("changes", ""), Map.entry("netAmount", "Net amount"), Map.entry("previousNetAmount", "was"),
            Map.entry("ratePerKg", "Rate/kg"), Map.entry("paymentModeFrom", "Payment mode from"),
            Map.entry("paymentModeTo", "to"), Map.entry("documentType", "Type"), Map.entry("fileName", "File"),
            Map.entry("reason", "Reason"), Map.entry("note", "Note"), Map.entry("remarks", "Remarks"),
            Map.entry("receiverName", "Receiver"), Map.entry("provider", "Provider"), Map.entry("providerCode", "Provider"),
            Map.entry("error", "Error"), Map.entry("route", "Route"), Map.entry("kind", "Kind"),
            Map.entry("forwarderNumber", "Forwarding No."), Map.entry("previousForwarderNumber", "was"),
            Map.entry("wallet", "Wallet"), Map.entry("removed", "Removed"));

    private final ShipmentService shipmentService;
    private final ObjectMapper objectMapper;
    private final ShipmentChangeLog changeLog;
    /** Blanks credit (To Be Billed) amounts for users below company admin; absent in plain unit tests. */
    private CreditAmountPolicy creditAmounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCreditAmounts(CreditAmountPolicy creditAmounts) {
        this.creditAmounts = creditAmounts;
    }

    /** Audit details that are a shipment's amount, left out of a credit shipment's history for users below company admin. */
    private static final java.util.Set<String> AMOUNT_KEYS = java.util.Set.of("netAmount", "previousNetAmount", "amount",
            "freight", "ratePerKg", "previousRatePerKg", "finalAmount", "systemNetAmount");

    /** Every field an edit changed, newest first: old → new, who and when (V220). Staff only, scoped like {@link #activity}. */
    @PreAuthorize(STAFF)
    public List<ShipmentChangeLog.Change> changes(UUID shipmentId) {
        Shipment shipment = shipmentService.getById(shipmentId);
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
        return changeLog.list(companyId, shipment.getId());
    }

    @PersistenceContext
    private EntityManager em;

    /** Where a manifest goes: its delivery branch, else the vendor it goes out with, else the city it was made for.
     *  Reads aliases {@code m} (manifests), {@code mb} (delivery branch) and {@code mv} (vendor branch). */
    private static final String MANIFEST_TO = "COALESCE(mb.branch_name, mv.branch_name, NULLIF(TRIM(m.destination_city), ''), "
            + "CASE WHEN m.delivery_mode = 'DIRECT_COMPANY_DELIVERY' THEN 'Direct Company Delivery' END)";
    private static final String MANIFEST_TO_JOINS = "LEFT JOIN branches mb ON mb.id = m.delivery_branch_id "
            + "LEFT JOIN branches mv ON mv.id = m.vendor_branch_id";

    /** Where each of these manifests goes, by manifest id; one with no known place is left out. Read for whoever may track
     *  the shipment: tracking is open to every branch, the manifests themselves are not. */
    public Map<UUID, String> manifestDestinations(java.util.Collection<UUID> manifestIds) {
        Map<UUID, String> out = new java.util.HashMap<>();
        List<byte[]> ids = manifestIds.stream().filter(java.util.Objects::nonNull).distinct().map(TimeOrderedUuid::toBytes).toList();
        if (ids.isEmpty()) return out;
        byte[] c = TimeOrderedUuid.toBytes(CompanyContext.getCompanyId()
                .orElseThrow(() -> new BusinessRuleException("No company is bound to this request.")));
        safely("manifest destinations", () -> rows("SELECT m.id, " + MANIFEST_TO + " FROM manifests m " + MANIFEST_TO_JOINS
                + " WHERE m.company_id = :c AND m.id IN (:ids)", Map.of("c", c, "ids", ids), r -> {
            if (r[1] != null) out.put(TimeOrderedUuid.fromBytes((byte[]) r[0]), str(r[1]));
        }));
        return out;
    }

    // Not one transaction: a source that fails (and marks a transaction rollback-only) must not fail the others.
    @PreAuthorize(STAFF)
    public List<Activity> activity(UUID shipmentId) {
        Shipment shipment = shipmentService.getById(shipmentId); // company and branch scoping, 404
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
        byte[] c = TimeOrderedUuid.toBytes(companyId), s = TimeOrderedUuid.toBytes(shipment.getId());
        List<Activity> out = new ArrayList<>();
        Map<String, String> riders = new LinkedHashMap<>();
        Map<String, String> riderIds = new LinkedHashMap<>();   // same keys; only a delivery boy's, not a co-loader's or vendor's
        List<Origin> origins = new ArrayList<>();

        safely("status history", () -> history(c, s, out));
        // A credit shipment's amounts stay with the company admin (CreditAmountPolicy): its history leaves them out.
        boolean hideAmounts = creditAmounts != null && creditAmounts.hides(shipment.getPaymentModeId());
        safely("audit log", () -> audit(c, s, out, riders, riderIds, origins, hideAmounts));
        safely("rejected delivery attempts", () -> rejectedAttempts(c, shipment.getId(), out));
        safely("hub out-scans", () -> rows("""
                SELECT h.scanned_at, hb.branch_name, m.manifest_number, %s, %s
                FROM hub_out_scans h LEFT JOIN branches hb ON hb.id = h.hub_branch_id LEFT JOIN manifests m ON m.id = h.manifest_id
                %s LEFT JOIN users u ON u.id = h.scanned_by
                WHERE h.company_id = :c AND h.shipment_id = :s AND h.deleted = 0""".formatted(name("u"), MANIFEST_TO, MANIFEST_TO_JOINS), c, s,
                r -> out.add(new Activity(at(r[0]), "MOVEMENT", "Hub out-scan", r[4] == null ? null : "To: " + r[4], str(r[3]), str(r[1]), str(r[2]), null))));
        safely("hub exceptions", () -> rows("""
                SELECT e.raised_at, e.exception_type, e.remarks, %s, hb.branch_name, e.resolved_at, e.resolution_remarks, %s
                FROM shipment_exceptions e LEFT JOIN branches hb ON hb.id = e.hub_branch_id
                LEFT JOIN users u ON u.id = e.raised_by LEFT JOIN users r ON r.id = e.resolved_by
                WHERE e.company_id = :c AND e.shipment_id = :s AND e.deleted = 0""".formatted(name("u"), name("r")), c, s, r -> {
            out.add(new Activity(at(r[0]), "EXCEPTION", "Exception raised: " + humanise(str(r[1])), str(r[2]), str(r[3]), str(r[4]), null, null));
            if (r[5] != null) {
                out.add(new Activity(at(r[5]), "EXCEPTION", "Exception resolved", str(r[6]), str(r[7]), str(r[4]), null, null));
            }
        }));
        safely("payments", () -> rows("""
                SELECT p.created_at, p.method, p.status, p.amount, p.paid_amount, p.paid_at, p.reference, p.gateway_payment_id, %s
                FROM shipment_payments p LEFT JOIN users u ON u.id = p.created_by
                WHERE p.company_id = :c AND p.shipment_id = :s AND p.deleted = 0""".formatted(name("u")), c, s, r -> {
            String method = humanise(str(r[1]));
            if (r[5] != null) {
                out.add(new Activity(at(r[5]), "PAYMENT", "Payment received " + rupees(r[4] != null ? r[4] : r[3]),
                        join(" · ", method, ref(str(r[6]), str(r[7]))), str(r[8]), null, null, null));
            } else {
                out.add(new Activity(at(r[0]), "PAYMENT", "Payment requested " + rupees(r[3]),
                        join(" · ", method, humanise(str(r[2]))), str(r[8]), null, null, null));
            }
        }));
        safely("wallet", () -> rows("""
                SELECT t.created_at, t.transaction_type, t.sub_transaction_type, t.amount, t.balance_after, t.remarks, w.wallet_number, %s
                FROM wallet_transactions t JOIN wallets w ON w.id = t.wallet_id LEFT JOIN users u ON u.id = t.created_by
                WHERE t.company_id = :c AND t.reference_type = 'SHIPMENT' AND t.reference_id = :n AND t.deleted = 0""".formatted(name("u")),
                Map.of("c", c, "n", shipment.getShipmentNumber()), r -> out.add(new Activity(at(r[0]), "WALLET",
                        ("CR".equals(str(r[1])) ? "Wallet credit " : "Wallet debit ") + rupees(r[3]),
                        join(" · ", walletType(str(r[2])), str(r[5]), r[4] == null ? null : "balance " + rupees(r[4])),
                        str(r[7]), null, str(r[6]), null))));
        safely("e-way bill", () -> rows("""
                SELECT b.created_at, b.eway_bill_number, b.status, b.part_a_generated_at, b.part_b_generated_at, b.last_error,
                       b.updated_at, b.vehicle_number, %s
                FROM eway_bill b LEFT JOIN users u ON u.id = b.created_by
                WHERE b.company_id = :c AND b.shipment_id = :s AND b.deleted = 0""".formatted(name("u")), c, s, r -> {
            out.add(new Activity(at(r[0]), "EWAY_BILL", "E-way bill details added", null, str(r[8]), null, null, null));
            if (r[3] != null) {
                out.add(new Activity(at(r[3]), "EWAY_BILL", "E-way bill generated", null, null, null, str(r[1]), null));
            }
            if (r[4] != null) {
                out.add(new Activity(at(r[4]), "EWAY_BILL", "E-way bill vehicle updated (Part B)", null, null, null, str(r[1]), str(r[7])));
            }
            if ("CANCELLED".equals(str(r[2]))) {
                out.add(new Activity(at(r[6]), "EWAY_BILL", "E-way bill cancelled", null, null, null, str(r[1]), null));
            } else if (r[5] != null && r[3] == null) {
                out.add(new Activity(at(r[6]), "EWAY_BILL", "E-way bill not generated", str(r[5]), null, null, null, null));
            }
        }));
        safely("POD checks", () -> rows("""
                SELECT p.verified_at, p.verification_status, p.verification_score, p.reviewed_at, p.review_remarks, %s, p.created_at
                FROM pod_verification p LEFT JOIN users u ON u.id = p.reviewed_by
                WHERE p.company_id = :c AND p.shipment_id = :s AND p.deleted = 0""".formatted(name("u")), c, s, r -> {
            out.add(new Activity(at(r[0] != null ? r[0] : r[6]), "POD", "POD checked: " + humanise(str(r[1])),
                    r[2] == null ? null : "score " + plain(r[2]), null, null, null, null));
            if (r[3] != null) {
                out.add(new Activity(at(r[3]), "POD", "POD reviewed: " + humanise(str(r[1])), str(r[4]), str(r[5]), null, null, null));
            }
        }));
        safely("messages", () -> rows("""
                SELECT COALESCE(m.sent_at, m.created_at), m.channel, m.event_type, m.recipient, m.status, m.error_message
                FROM communication_log m WHERE m.company_id = :c AND m.shipment_id = :s AND m.deleted = 0""", c, s,
                r -> out.add(new Activity(at(r[0]), "MESSAGE", humanise(str(r[1])) + " " + humanise(str(r[2])).toLowerCase(Locale.ROOT),
                        join(" · ", "to " + str(r[3]), humanise(str(r[4])), str(r[5])), null, null, null, null))));
        safely("follow-ups", () -> rows("""
                SELECT f.created_at, f.title, f.status, f.completed_at, %s, %s
                FROM follow_up f LEFT JOIN users u ON u.id = f.created_by LEFT JOIN users d ON d.id = f.completed_by
                WHERE f.company_id = :c AND f.shipment_id = :s AND f.deleted = 0""".formatted(name("u"), name("d")), c, s, r -> {
            out.add(new Activity(at(r[0]), "FOLLOW_UP", "Follow-up: " + str(r[1]), humanise(str(r[2])), str(r[4]), null, null, null));
            if (r[3] != null) {
                out.add(new Activity(at(r[3]), "FOLLOW_UP", "Follow-up done: " + str(r[1]), null, str(r[5]), null, null, null));
            }
        }));
        safely("tickets", () -> rows("""
                SELECT t.created_at, t.ticket_number, t.subject, t.status, t.resolved_at, t.closed_at, %s
                FROM tickets t LEFT JOIN users u ON u.id = t.created_by_user_id
                WHERE t.company_id = :c AND t.related_shipment_id = :s AND t.deleted = 0""".formatted(name("u")), c, s, r -> {
            out.add(new Activity(at(r[0]), "TICKET", "Ticket opened: " + str(r[2]), humanise(str(r[3])), str(r[6]), null, str(r[1]), null));
            if (r[4] != null) out.add(new Activity(at(r[4]), "TICKET", "Ticket resolved", null, null, null, str(r[1]), null));
            if (r[5] != null) out.add(new Activity(at(r[5]), "TICKET", "Ticket closed", null, null, null, str(r[1]), null));
        }));
        safely("SLA", () -> rows("""
                SELECT b.detected_at, b.stage, b.hours_elapsed FROM shipment_sla_breaches b
                WHERE b.company_id = :c AND b.shipment_id = :s AND b.deleted = 0""", c, s,
                r -> out.add(new Activity(at(r[0]), "EXCEPTION", "Late: " + humanise(str(r[1])),
                        r[2] == null ? null : plain(r[2]) + " h", null, null, null, null))));
        safely("pickup", () -> rows("""
                SELECT p.created_at, p.pickup_no, p.picked_up_at, p.status, %s
                FROM pickup_requests p LEFT JOIN users u ON u.id = p.created_by
                WHERE p.company_id = :c AND p.shipment_id = :s AND p.deleted = 0""".formatted(name("u")), c, s, r -> {
            out.add(new Activity(at(r[0]), "PICKUP", "Pickup requested", humanise(str(r[3])), str(r[4]), null, str(r[1]), null));
            if (r[2] != null) out.add(new Activity(at(r[2]), "PICKUP", "Picked up from the customer", null, null, null, str(r[1]), null));
        }));
        safely("invoice", () -> rows("""
                SELECT i.created_at, i.invoice_number, i.invoice_date, l.amount, %s
                FROM customer_invoice_lines l JOIN customer_invoices i ON i.id = l.invoice_id LEFT JOIN users u ON u.id = i.created_by
                WHERE l.company_id = :c AND l.shipment_id = :s AND l.deleted = 0 AND i.deleted = 0""".formatted(name("u")), c, s,
                r -> out.add(new Activity(at(r[0]), "BILLING", "Billed to the customer " + rupees(r[3]),
                        r[2] == null ? null : "invoice date " + r[2], str(r[4]), null, str(r[1]), null))));

        // The rider (or co-loader) of each DRS line, from its assignment's audit entry.
        for (int i = 0; i < out.size(); i++) {
            Activity a = out.get(i);
            if ("Out for delivery".equals(a.title())) {
                String rider = nearest(riders, a.at());
                if (rider != null) {
                    out.set(i, new Activity(a.at(), a.kind(), a.title(), join(" · ", a.details(), rider), a.user(), a.branch(),
                            a.reference(), a.vehicle(), a.userDetails(), a.device()));
                }
            }
        }
        markOfficeEntries(out, riders, riderIds);
        List<Activity> done = withUsers(out, origins);
        done.sort(Comparator.comparing(Activity::at, Comparator.nullsLast(Comparator.naturalOrder())));
        return done;
    }

    // ------------------------------------------------------------------ sources

    private void history(byte[] c, byte[] s, List<Activity> out) {
        rows("""
                SELECT h.changed_at, h.status, h.previous_status, h.remarks, h.manual_override, b.branch_name, m.manifest_number,
                       v.vehicle_number, COALESCE(%s, CONCAT(HEX(h.changed_by), '|')), %s
                FROM shipment_status_history h LEFT JOIN branches b ON b.id = h.branch_id LEFT JOIN manifests m ON m.id = h.manifest_id
                %s LEFT JOIN vehicles v ON v.id = h.vehicle_id LEFT JOIN users u ON u.id = h.changed_by
                WHERE h.company_id = :c AND h.shipment_id = :s AND h.deleted = 0 AND h.superseded = 0
                ORDER BY h.changed_at, h.id""".formatted(name("u"), MANIFEST_TO, MANIFEST_TO_JOINS), c, s, r -> {
            String status = str(r[1]);
            String remarks = str(r[3]);
            String title = STATUS_TITLES.getOrDefault(status, humanise(status));
            if (status != null && status.equals(str(r[2])) && remarks != null) {
                title = remarks.length() > 80 ? title : remarks;   // a note on the same status (e.g. a delivery choice)
                remarks = remarks.length() > 80 ? remarks : null;
            }
            if (truthy(r[4])) {
                title += " (status changed by hand)";
            }
            String reference = str(r[6]);
            String drs = drsOf(remarks);
            if (drs != null) {
                reference = drs;
                remarks = remarks.contains("local delivery") ? "Local delivery from the booking branch" : null;
            } else if (remarks != null && GENERIC_REMARKS.contains(remarks.trim().toLowerCase(Locale.ROOT))) {
                remarks = null;   // says no more than the title
            }
            if (r[9] != null && ("MANIFEST_CREATED".equals(status) || "DISPATCHED".equals(status))) {
                remarks = join(" · ", "To: " + r[9], remarks);
            }
            out.add(new Activity(at(r[0]), kindOf(status), title, remarks, str(r[8]), str(r[5]), reference, str(r[7])));
        });
    }

    private void audit(byte[] c, byte[] s, List<Activity> out, Map<String, String> riders, Map<String, String> riderIds, List<Origin> origins,
                       boolean hideAmounts) {
        rows("""
                SELECT a.occurred_at, a.action, a.details, COALESCE(%s, CONCAT(COALESCE(HEX(a.actor_id), ''), '|', COALESCE(a.actor_email, ''))), a.ip_address, a.user_agent
                FROM audit_logs a LEFT JOIN users u ON u.id = a.actor_id
                WHERE a.company_id = :c AND a.entity_type = 'Shipment' AND a.entity_id = :s AND a.success = 1
                ORDER BY a.occurred_at""".formatted(name("u")), c, s, r -> {
            String action = str(r[1]);
            Map<String, Object> details = details(str(r[2]));
            String device = device(str(r[5]), str(r[4]));
            String who = str(r[3]);
            if (device != null && who != null) {
                origins.add(new Origin(at(r[0]), who.substring(0, who.indexOf('|') + 1), device));
            }
            if ("SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED".equals(action)) {
                String rider = person(details);
                if (rider != null) {
                    riders.put(at(r[0]).toString(), rider);
                    if (details.get("deliveryUserId") != null) {
                        riderIds.put(at(r[0]).toString(), java.util.HexFormat.of().withUpperCase().formatHex(
                                TimeOrderedUuid.toBytes(UUID.fromString(details.get("deliveryUserId").toString()))));
                    }
                }
                return;
            }
            if (action == null || SHOWN_BY_HISTORY.contains(action)) {
                return;
            }
            String title = AUDIT_TITLES.getOrDefault(action, humanise(action.replaceFirst("^SHIPMENT_", "")));
            if ("SHIPMENT_UPDATED".equals(action)) {
                if (details.containsKey("paymentModeTo")) title = "Payment mode changed";
                else if (details.containsKey("ratePerKg")) title = "Rate/kg changed";
                else if (details.containsKey("forwarderNumber")) title = "Forwarding No. updated";
            }
            out.add(new Activity(at(r[0]), kindOfAudit(action), title, describe(details, hideAmounts), who, null, null, null, null, device));
        });
    }

    /**
     * Failed-delivery entries the server refused (e.g. a rider without the photo at the address). They change nothing on the
     * shipment, so only the request log has them; without them an office entry made afterwards looks like the first one.
     */
    private void rejectedAttempts(byte[] c, UUID shipmentId, List<Activity> out) {
        rows("""
                SELECT l.occurred_at, l.error_message, JSON_UNQUOTE(JSON_EXTRACT(l.new_value, '$.reason')),
                       COALESCE(%s, CONCAT(COALESCE(HEX(l.user_id), ''), '|', COALESCE(l.username, ''))), l.browser, l.os, l.ip_address
                FROM activity_logs l LEFT JOIN users u ON u.id = l.user_id
                WHERE l.company_id = :c AND l.entity_type = 'Shipment Movement' AND l.entity_id = :id AND l.status = 'FAILURE'
                  AND l.request_method = 'POST' AND l.api_endpoint LIKE '%%/undelivered' AND l.deleted = 0
                ORDER BY l.occurred_at""".formatted(name("u")), Map.of("c", c, "id", shipmentId.toString()),
                r -> out.add(new Activity(at(r[0]), "DELIVERY", "Failed delivery not saved" + reasonSuffix(str(r[2])),
                        "Rejected: " + (str(r[1]) == null ? "no reason recorded" : str(r[1])), str(r[3]), null, null, null, null,
                        loggedDevice(str(r[4]), str(r[5]), str(r[6])))));
    }

    /** ": Premises closed" for PREMISES_CLOSED; nothing when the request had no known reason. */
    static String reasonSuffix(String code) {
        try {
            return code == null ? "" : ": " + com.courier.modules.shipment.domain.UndeliveredReason.valueOf(code).getLabel();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** As {@link #device}, from the request log, which keeps the parsed browser and OS ("Unknown" for the mobile app). */
    static String loggedDevice(String browser, String os, String ip) {
        boolean known = browser != null && !"Unknown".equalsIgnoreCase(browser);
        String what = !known ? "App (not a web browser)" : os == null || "Unknown".equalsIgnoreCase(os) ? browser : browser + " on " + os;
        return join(" · ", what, ip == null ? null : "IP " + ip);
    }

    /**
     * Says "Entered by office for rider X" on a failed attempt recorded by someone other than the rider who had the parcel: the
     * rider of the last "Out for delivery" before it. Nothing for a co-loader's or vendor's run, or an API key's entry.
     */
    static void markOfficeEntries(List<Activity> list, Map<String, String> riders, Map<String, String> riderIds) {
        for (int i = 0; i < list.size(); i++) {
            Activity a = list.get(i);
            int bar = a.user() == null ? -1 : a.user().indexOf('|');
            if (a.at() == null || bar <= 0 || bar == a.user().length() - 1 || !(failedAttempt(a.title()) || failedAttempt(a.details()))) {
                continue;
            }
            Instant sentOut = list.stream().filter(o -> "Out for delivery".equals(o.title()) && o.at() != null && !o.at().isAfter(a.at()))
                    .map(Activity::at).max(Comparator.naturalOrder()).orElse(null);
            String rider = nearest(riders, sentOut);
            String riderId = nearest(riderIds, sentOut);
            if (rider == null || riderId == null || !rider.startsWith("Rider: ") || riderId.equalsIgnoreCase(a.user().substring(0, bar))) {
                continue;
            }
            list.set(i, new Activity(a.at(), a.kind(), a.title(),
                    join(" · ", a.details(), "Entered by office for rider " + rider.substring("Rider: ".length())),
                    a.user(), a.branch(), a.reference(), a.vehicle(), a.userDetails(), a.device()));
        }
    }

    private static boolean failedAttempt(String text) {
        return text != null && text.matches("(?s)Delivery attempt \\d+ failed: .*");
    }

    /** "Rider: Name" / "Co-loader: Name" / "Vendor: Name" for an assignment's audit details. */
    private String person(Map<String, Object> d) {
        try {
            if (d.get("deliveryUserId") != null) {
                Object n = single("SELECT " + plainName("u") + " FROM users u WHERE u.id = :id",
                        TimeOrderedUuid.toBytes(UUID.fromString(d.get("deliveryUserId").toString())));
                return n == null ? null : "Rider: " + n;
            }
            if (d.get("coLoaderId") != null) {
                Object n = single("SELECT name FROM co_loaders WHERE id = :id",
                        TimeOrderedUuid.toBytes(UUID.fromString(d.get("coLoaderId").toString())));
                return n == null ? null : "Co-loader: " + n;
            }
            if (d.get("vendorBranchId") != null) {
                Object n = single("SELECT branch_name FROM branches WHERE id = :id",
                        TimeOrderedUuid.toBytes(UUID.fromString(d.get("vendorBranchId").toString())));
                return n == null ? null : "Vendor: " + n;
            }
        } catch (RuntimeException e) {
            log.debug("Activity: no rider name: {}", e.getMessage());
        }
        return null;
    }

    private Object single(String sql, byte[] id) {
        List<?> r = em.createNativeQuery(sql).setParameter("id", id).getResultList();
        return r.isEmpty() ? null : r.get(0);
    }

    /** The rider recorded within two minutes of a DRS line. */
    private static String nearest(Map<String, String> riders, Instant at) {
        if (at == null) return null;
        String best = null;
        long bestGap = 120;
        for (Map.Entry<String, String> e : riders.entrySet()) {
            long gap = Math.abs(Instant.parse(e.getKey()).getEpochSecond() - at.getEpochSecond());
            if (gap <= bestGap) {
                bestGap = gap;
                best = e.getValue();
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ users

    /**
     * Turns each step's "&lt;hex id&gt;|&lt;name&gt;" into the name and the user's details (one query for all of them), and gives a
     * step with no device the device of the nearest audit entry by the same user within three seconds (a status step and its audit
     * entry are one action).
     */
    private List<Activity> withUsers(List<Activity> list, List<Origin> origins) {
        Map<String, UserDetails> users = new java.util.HashMap<>();
        List<String> ids = list.stream().map(Activity::user).filter(u -> u != null && u.indexOf('|') > 0)
                .map(u -> u.substring(0, u.indexOf('|'))).distinct().toList();
        if (!ids.isEmpty()) {
            safely("users", () -> rows("""
                    SELECT HEX(u.id), %s, u.employee_code, u.mobile, u.email, b.branch_name, u.designation,
                           (SELECT GROUP_CONCAT(DISTINCT cr.role_name ORDER BY cr.role_name SEPARATOR ', ')
                              FROM user_company_roles ucr JOIN company_roles cr ON cr.id = ucr.role_id
                             WHERE ucr.user_id = u.id AND ucr.deleted = 0),
                           (SELECT GROUP_CONCAT(DISTINCT ur.role ORDER BY ur.role SEPARATOR ',') FROM user_roles ur WHERE ur.user_id = u.id)
                    FROM users u LEFT JOIN branches b ON b.id = u.branch_id
                    WHERE HEX(u.id) IN (:ids)""".formatted(plainName("u")), Map.of("ids", ids), r -> users.put(str(r[0]),
                    new UserDetails(str(r[1]), str(r[2]), roles(str(r[7]), str(r[8])), str(r[6]), str(r[5]), str(r[3]), str(r[4])))));
        }
        Map<String, String> customerNames = customerNames(ids);
        // A step done through the partner API is by the API key (no user): "API: GrandSpeed".
        List<String> apiIds = ids.stream().filter(id -> !users.containsKey(id)).toList();
        Map<String, String> apiNames = new java.util.HashMap<>();
        if (!apiIds.isEmpty()) {
            safely("API keys", () -> rows("SELECT HEX(id), name FROM partner_api_keys WHERE HEX(id) IN (:ids)", Map.of("ids", apiIds),
                    r -> apiNames.put(str(r[0]), "API: " + str(r[1]))));
        }
        List<Activity> out = new ArrayList<>(list.size());
        for (Activity a : list) {
            String packed = a.user();
            if (packed == null || packed.indexOf('|') < 0) {
                out.add(a);
                continue;
            }
            String hex = packed.substring(0, packed.indexOf('|'));
            String plain = packed.substring(packed.indexOf('|') + 1);
            UserDetails details = hex.isEmpty() ? null : users.get(hex);
            String device = a.device();
            if (device == null && a.at() != null && !hex.isEmpty()) {
                long when = a.at().toEpochMilli();
                device = origins.stream().filter(o -> o.userHex().equals(hex + "|") && o.at() != null
                                && Math.abs(o.at().toEpochMilli() - when) <= 3000)
                        .min(Comparator.comparingLong(o -> Math.abs(o.at().toEpochMilli() - when)))
                        .map(Origin::device).orElse(null);
            }
            if (apiNames.containsKey(hex)) plain = apiNames.get(hex);
            if (customerNames.containsKey(hex)) plain = customerNames.get(hex);
            out.add(a.with(plain.isEmpty() ? null : plain, details, device));
        }
        return out;
    }

    /** Of these users (hex ids), the customer portal logins: the business customer they act for, "HK Data Services (CUST-012)". */
    Map<String, String> customerNames(List<String> ids) {
        Map<String, String> names = new java.util.HashMap<>();
        if (!ids.isEmpty()) {
            safely("customers", () -> rows("""
                    SELECT HEX(u.id), COALESCE(NULLIF(TRIM(c.company_name), ''), TRIM(CONCAT_WS(' ', c.first_name, c.last_name))), c.customer_code
                    FROM users u JOIN customers c ON c.id = u.customer_id
                    WHERE HEX(u.id) IN (:ids)""", Map.of("ids", ids), r -> names.put(str(r[0]), str(r[1]) + " (" + str(r[2]) + ")")));
        }
        return names;
    }

    /** The company's role names when set, else the system roles ("BRANCH_MANAGER" → "Branch manager"). */
    static String roles(String companyRoles, String systemRoles) {
        if (companyRoles != null && !companyRoles.isBlank()) return companyRoles;
        if (systemRoles == null || systemRoles.isBlank()) return null;
        List<String> names = new ArrayList<>();
        for (String r : systemRoles.split(",")) names.add(humanise(r));
        return String.join(", ", names);
    }

    /** "Chrome on Windows · 49.36.10.2", "Android app · …": where a step was done from, from the browser's User-Agent. */
    static String device(String userAgent, String ip) {
        String what = null;
        if (userAgent != null && !userAgent.isBlank()) {
            String ua = userAgent.toLowerCase(Locale.ROOT);
            String os = ua.contains("android") ? "Android" : ua.contains("iphone") || ua.contains("ipad") ? "iPhone"
                    : ua.contains("windows") ? "Windows" : ua.contains("mac os") ? "Mac" : ua.contains("linux") ? "Linux" : null;
            boolean app = ua.contains("okhttp") || ua.contains("dart") || ua.contains("cfnetwork") || ua.contains("expo")
                    || ua.contains("reactnative");
            String browser = ua.contains("edg/") ? "Edge" : ua.contains("chrome/") ? "Chrome" : ua.contains("firefox/") ? "Firefox"
                    : ua.contains("safari/") ? "Safari" : null;
            what = app ? (os == null ? "Mobile app" : os + " app")
                    : browser != null ? browser + (os == null ? "" : " on " + os) : os;
        }
        return join(" · ", what, ip == null || ip.isBlank() ? null : "IP " + ip.trim());
    }

    // ------------------------------------------------------------------ helpers

    @SuppressWarnings("unchecked")
    private void rows(String sql, byte[] c, byte[] s, Consumer<Object[]> each) {
        rows(sql, Map.of("c", c, "s", s), each);
    }

    @SuppressWarnings("unchecked")
    private void rows(String sql, Map<String, Object> params, Consumer<Object[]> each) {
        var q = em.createNativeQuery(sql);
        params.forEach(q::setParameter);
        for (Object row : q.getResultList()) {
            each.accept(row instanceof Object[] a ? a : new Object[]{row});
        }
    }

    /** One source failing (a table a company's database lacks) leaves the others. */
    private static void safely(String what, Runnable read) {
        try {
            read.run();
        } catch (RuntimeException e) {
            log.warn("Shipment activity: could not read {}: {}", what, e.getMessage());
        }
    }

    private Map<String, Object> details(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** "Receiver: A → B; Weight (kg): 2 → 3 · Net amount 590 (was 520)". */
    static String describe(Map<String, Object> d) {
        return describe(d, false);
    }

    /** {@code hideAmounts}: a credit shipment seen below company admin, so its net amount is left out. */
    static String describe(Map<String, Object> d, boolean hideAmounts) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> e : d.entrySet()) {
            String label = DETAIL_LABELS.get(e.getKey());
            Object v = e.getValue();
            if (label == null || v == null || v.toString().isBlank()) continue;
            if (hideAmounts && AMOUNT_KEYS.contains(e.getKey())) continue;
            if (e.getKey().equals("previousNetAmount")) continue;
            String text = label.isEmpty() ? v.toString() : label + " " + number(v);
            if (e.getKey().equals("netAmount") && d.get("previousNetAmount") != null
                    && !number(d.get("previousNetAmount")).equals(number(v))) {
                text += " (was " + number(d.get("previousNetAmount")) + ")";
            }
            parts.add(text);
        }
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    /** "DRS DRS-00012" → "DRS-00012": the DRS number a history line names (V… onward; older lines say just "DRS"). */
    static String drsOf(String remarks) {
        if (remarks == null) return null;
        var m = java.util.regex.Pattern.compile("^(?:DRS|Taken off DRS)(?: \\(local delivery from the booking branch\\))? (\\S+)$")
                .matcher(remarks.trim());
        return m.matches() ? m.group(1) : null;
    }

    private static String kindOf(String status) {
        if (status == null) return "MOVEMENT";
        return switch (status) {
            case "BOOKED" -> "BOOKING";
            case "OUT_FOR_DELIVERY", "DELIVERED", "UNDELIVERED", "RETURNED", "RTO" -> "DELIVERY";
            case "CANCELLED" -> "BOOKING";
            case "FORWARDED" -> "FORWARDING";
            default -> "MOVEMENT";
        };
    }

    private static String kindOfAudit(String action) {
        return switch (action) {
            case "SHIPMENT_UPDATED" -> "EDIT";
            case "SHIPMENT_DOCUMENT_UPLOADED", "SHIPMENT_IMAGE_UPLOADED" -> "DOCUMENT";
            case "SHIPMENT_POD_UPLOADED", "SHIPMENT_DELIVERED_WITHOUT_POD", "SHIPMENT_POD_ADDED", "SHIPMENT_POD_REMOVED" -> "POD";
            case "SHIPMENT_FORWARD_FAILED" -> "FORWARDING";
            case "SHIPMENT_PAYMENT_RECEIVED" -> "PAYMENT";
            default -> "MOVEMENT";
        };
    }

    /** The wallet entry's type as Wallet screens name it (SBK → Shipment Booking). */
    private static String walletType(String code) {
        try {
            return code == null ? null : com.courier.modules.finance.domain.SubTransactionType.valueOf(code).getLabel();
        } catch (IllegalArgumentException e) {
            return humanise(code);
        }
    }

    /** "105.0000" → "105"; text stays as it is. */
    static String number(Object v) {
        String t = String.valueOf(v);
        try {
            return new BigDecimal(t).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return t;
        }
    }

    static String humanise(String code) {
        if (code == null || code.isBlank()) return null;
        String s = code.trim().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static Instant at(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.LocalDateTime l) return l.toInstant(java.time.ZoneOffset.UTC);
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        return null;
    }

    private static String str(Object v) {
        if (v == null) return null;
        String s = v.toString();
        return s.isBlank() ? null : s;
    }

    private static boolean truthy(Object v) {
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() != 0;
    }

    private static String plain(Object v) {
        return v instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : String.valueOf(v);
    }

    private static String rupees(Object v) {
        return v == null ? "" : "₹" + (v instanceof BigDecimal b ? b.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() : v);
    }

    private static String ref(String a, String b) {
        return a != null ? "ref " + a : b != null ? "ref " + b : null;
    }

    private static String join(String sep, String... parts) {
        List<String> kept = new ArrayList<>();
        for (String p : parts) if (p != null && !p.isBlank()) kept.add(p);
        return kept.isEmpty() ? null : String.join(sep, kept);
    }
}
