package com.courier.modules.partnerapi.application;

import com.courier.modules.partnerapi.domain.PartnerApiSettings;
import com.courier.modules.partnerapi.domain.PartnerApiSettingsRepository;
import com.courier.modules.partnerapi.domain.PartnerOrderRepository;
import com.courier.modules.partnerapi.domain.PartnerWebhookEvent;
import com.courier.modules.partnerapi.domain.PartnerWebhookEventRepository;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Status updates to a partner (webhooks), the transactional-outbox way:
 * <ol>
 *   <li>every status-history line of a partner's shipment writes a {@code partner_webhook_events} row inside the same
 *       transaction — kept exactly when the change is kept, never lost by a crash in between;</li>
 *   <li>a job sends due rows: POST to the partner's URL, JSON, signed {@code X-OCCPL-Signature} = hex HMAC-SHA256(secret,
 *       timestamp + "\n" + body) with {@code X-OCCPL-Timestamp};</li>
 *   <li>a 2xx answer is SENT; anything else is retried after 1 min, 5 min, 15 min, 1 h, 6 h and 24 h, then FAILED (staff can
 *       send it again).</li>
 * </ol>
 * The body is built when it is sent, so a delivered update carries the POD files added since (as links valid 7 days).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PartnerWebhooks {

    static final List<Duration> RETRIES = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofHours(1), Duration.ofHours(6), Duration.ofHours(24));
    private static final int BATCH = 50;

    private final PartnerApiSettingsRepository settingsRepository;
    private final PartnerWebhookEventRepository events;
    private final PartnerOrderRepository orders;
    private final ShipmentRepository shipments;
    private final PartnerStatus partnerStatus;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager txManager;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    // ------------------------------------------------------------------ recording (in the status change's transaction)

    @EventListener
    public void on(ShipmentEvent.StatusRecorded e) {
        try {
            Shipment s = shipments.findByIdWithinCompany(e.shipmentId(), e.companyId()).orElse(null);
            if (s == null || s.getBusinessCustomerId() == null) return;
            PartnerStatus.Event ev = partnerStatus.event(e.status(), e.previousStatus(), e.remarks(), s.isRto());
            if (ev != null) record(s, ev.code(), e.occurredAt(), e.remarks(), e.branchId());
        } catch (RuntimeException ex) {
            log.warn("Partner webhook: update for shipment {} not recorded: {}", e.shipmentId(), ex.getMessage());
        }
    }

    @EventListener
    public void on(ShipmentEvent.PodAttached e) {
        try {
            Shipment s = shipments.findByIdWithinCompany(e.shipmentId(), e.companyId()).orElse(null);
            if (s == null || s.getBusinessCustomerId() == null || s.getStatus() != ShipmentStatus.DELIVERED) return;
            record(s, "POD_UPLOADED", e.occurredAt(), null, null);
        } catch (RuntimeException ex) {
            log.warn("Partner webhook: POD update for shipment {} not recorded: {}", e.shipmentId(), ex.getMessage());
        }
    }

    private void record(Shipment s, String code, Instant at, String remarks, UUID branchId) {
        PartnerApiSettings settings = settingsRepository.findForCustomer(s.getCompanyId(), s.getBusinessCustomerId()).orElse(null);
        if (settings == null || !settings.isEnabled() || !settings.isWebhookEnabled() || blank(settings.getWebhookUrl())) return;
        PartnerWebhookEvent row = PartnerWebhookEvent.builder()
                .customerId(s.getBusinessCustomerId()).shipmentId(s.getId()).eventType(code)
                .occurredAt(at == null ? Instant.now() : at).sequence(events.lastSequence(s.getId()) + 1)
                .remarks(remarks == null ? null : remarks.length() > 500 ? remarks.substring(0, 500) : remarks)
                .branchId(branchId).nextAttemptAt(Instant.now()).build();
        row.setCompanyId(s.getCompanyId());
        events.save(row);
    }

    // ------------------------------------------------------------------ sending

    @Scheduled(fixedDelayString = "${app.partner-api.webhook-interval-ms:15000}", initialDelay = 30000)
    public void sendDue() {
        List<PartnerWebhookEvent> due;
        try {
            due = new TransactionTemplate(txManager).execute(t -> events.findDue(Instant.now(), PageRequest.of(0, BATCH)));
        } catch (RuntimeException e) {
            log.warn("Partner webhook: could not read due updates: {}", e.getMessage());
            return;
        }
        if (due == null) return;
        for (PartnerWebhookEvent e : due) {
            try {
                send(e.getId(), false);
            } catch (RuntimeException ex) {
                log.warn("Partner webhook {}: {}", e.getId(), ex.getMessage());
            }
        }
    }

    /** What one send did. */
    public record Attempt(boolean ok, Integer httpStatus, String error) {
    }

    /** Sends one update now and records the outcome. {@code manual}: staff pressed Resend (counts afresh). */
    public Attempt send(UUID eventId, boolean manual) {
        TransactionTemplate t = new TransactionTemplate(txManager);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return t.execute(status -> {
            PartnerWebhookEvent e = events.findById(eventId).orElse(null);
            if (e == null) return new Attempt(false, null, "No such update.");
            if (manual) e.setAttempts(0);
            PartnerApiSettings settings = settingsRepository.findForCustomer(e.getCompanyId(), e.getCustomerId()).orElse(null);
            Shipment s = shipments.findByIdWithinCompany(e.getShipmentId(), e.getCompanyId()).orElse(null);
            Attempt a;
            if (settings == null || !settings.isWebhookEnabled() || blank(settings.getWebhookUrl()) || blank(settings.getWebhookSecret())) {
                a = new Attempt(false, null, "Status updates are switched off or have no URL / secret.");
            } else if (s == null) {
                a = new Attempt(false, null, "The shipment is gone.");
            } else {
                String body = payload(e, s);
                e.setPayload(body);
                a = post(settings.getWebhookUrl(), settings.getWebhookSecret(), e.getEventType(), e.getId().toString(), body);
            }
            e.setAttempts(e.getAttempts() + 1);
            e.setLastAttemptAt(Instant.now());
            e.setLastHttpStatus(a.httpStatus());
            e.setLastError(a.error() == null ? null : a.error().length() > 500 ? a.error().substring(0, 500) : a.error());
            if (a.ok()) {
                e.setState("SENT");
                e.setSentAt(Instant.now());
            } else if (e.getAttempts() > RETRIES.size()) {
                e.setState("FAILED");
            } else {
                e.setState("PENDING");
                e.setNextAttemptAt(Instant.now().plus(RETRIES.get(e.getAttempts() - 1)));
            }
            events.save(e);
            return a;
        });
    }

    /** A signed test update to the given URL (the admin's "Send test"), not recorded. */
    public Attempt test(String url, String secret, String customerName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", "test-" + UUID.randomUUID());
        body.put("event", "TEST");
        body.put("description", "Test update from OCCPL for " + customerName + ": your endpoint is reachable and the signature can be checked.");
        body.put("occurredAt", Instant.now().toString());
        try {
            return post(url, secret, "TEST", body.get("eventId").toString(), objectMapper.writeValueAsString(body));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return new Attempt(false, null, ex.getMessage());
        }
    }

    /** The update as the partner receives it. */
    String payload(PartnerWebhookEvent e, Shipment s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventId", e.getId().toString());
        m.put("event", e.getEventType());
        m.put("description", PartnerStatus.describe(e.getEventType()));
        m.put("occurredAt", e.getOccurredAt().toString());
        m.put("sequence", e.getSequence());
        m.put("awb", s.getShipmentNumber());
        m.put("orderNumber", orders.findByShipment(s.getId()).map(o -> o.getOrderNumber()).orElse(null));
        m.put("status", partnerStatus.code(s));
        m.put("location", partnerStatus.location(e.getBranchId()));
        m.put("remarks", e.getRemarks());
        if ("DELIVERED".equals(e.getEventType()) || "POD_UPLOADED".equals(e.getEventType())) {
            m.put("pod", partnerStatus.pod(s, Duration.ofDays(7)));
        }
        try {
            return objectMapper.writeValueAsString(m);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Attempt post(String url, String secret, String event, String eventId, String body) {
        try {
            URI uri = PartnerUrls.check(url);
            String ts = String.valueOf(Instant.now().getEpochSecond());
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "OCCPL-Webhooks/1")
                    .header("X-OCCPL-Event", event)
                    .header("X-OCCPL-Event-Id", eventId)
                    .header("X-OCCPL-Timestamp", ts)
                    .header("X-OCCPL-Signature", PartnerSignature.sign(secret, ts + "\n" + body))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            boolean ok = res.statusCode() >= 200 && res.statusCode() < 300;
            String text = res.body() == null ? "" : res.body();
            return new Attempt(ok, res.statusCode(), ok ? null : "HTTP " + res.statusCode() + (text.isBlank() ? "" : ": "
                    + (text.length() > 200 ? text.substring(0, 200) : text)));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Attempt(false, null, "Interrupted");
        } catch (Exception ex) {
            return new Attempt(false, null, ex.getClass().getSimpleName() + (ex.getMessage() == null ? "" : ": " + ex.getMessage()));
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** Where updates may go: an https address on the public internet (never this server's own network). */
    public static final class PartnerUrls {
        private PartnerUrls() {
        }

        public static URI check(String url) {
            URI uri;
            try {
                uri = URI.create(url == null ? "" : url.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Not a valid URL.");
            }
            // -Dpartner.webhooks.allow-local=true: a developer's own machine (http, localhost). Never set on a server.
            if (Boolean.getBoolean("partner.webhooks.allow-local") && uri.getHost() != null) return uri;
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                throw new IllegalArgumentException("The URL must start with https://");
            }
            try {
                for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                    if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                            || a.isMulticastAddress() || isUniqueLocal(a) || isCarrierNat(a)) {
                        throw new IllegalArgumentException("The URL must be on the public internet, not a private address.");
                    }
                }
            } catch (java.net.UnknownHostException e) {
                throw new IllegalArgumentException("The host " + uri.getHost() + " cannot be found.");
            }
            return uri;
        }

        private static boolean isUniqueLocal(InetAddress a) {
            byte[] b = a.getAddress();
            return b.length == 16 && (b[0] & 0xfe) == 0xfc;
        }

        private static boolean isCarrierNat(InetAddress a) {
            byte[] b = a.getAddress();
            return b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
        }
    }
}
