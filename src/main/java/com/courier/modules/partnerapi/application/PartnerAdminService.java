package com.courier.modules.partnerapi.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.partnerapi.domain.PartnerApiKey;
import com.courier.modules.partnerapi.domain.PartnerApiKeyRepository;
import com.courier.modules.partnerapi.domain.PartnerApiSettings;
import com.courier.modules.partnerapi.domain.PartnerApiSettingsRepository;
import com.courier.modules.partnerapi.domain.PartnerServiceableArea;
import com.courier.modules.partnerapi.domain.PartnerServiceableAreaRepository;
import com.courier.modules.partnerapi.domain.PartnerWebhookEvent;
import com.courier.modules.partnerapi.domain.PartnerWebhookEventRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * OCCPL's side of a partner integration (company admin): the customer's API settings (pickup hub, AWB series, status
 * update URL and secret), their access keys, the pincodes / cities they may book to, and the log of status updates sent.
 */
@Service
@RequiredArgsConstructor
public class PartnerAdminService {

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final PartnerApiSettingsRepository settingsRepository;
    private final PartnerApiKeyRepository keys;
    private final PartnerServiceableAreaRepository areaRepository;
    private final PartnerWebhookEventRepository events;
    private final PartnerAreas areas;
    private final PartnerWebhooks webhooks;
    private final CustomerPortalLookup customers;
    private final BranchService branchService;
    private final ShipmentRepository shipments;
    private final AuditService auditService;

    @PersistenceContext
    private EntityManager em;

    // ------------------------------------------------------------------ views

    public record SettingsView(UUID customerId, String customerCode, String customerName, boolean configured, boolean enabled,
                               UUID bookingBranchId, String awbPrefix, long awbNext, String nextAwb, String webhookUrl,
                               boolean webhookEnabled, boolean webhookSecretSet, long serviceablePincodes) {
    }

    public record SaveSettings(Boolean enabled, UUID bookingBranchId, String awbPrefix, Long awbNext, String webhookUrl,
                               Boolean webhookEnabled) {
    }

    public record KeyView(UUID id, String name, String accessKey, String status, Instant createdAt, Instant lastUsedAt,
                          Instant revokedAt) {
    }

    /** A new key: the secret is in this answer only, never again. */
    public record CreatedKey(KeyView key, String secret) {
    }

    public record AreaView(UUID id, String kind, String pincode, UUID cityId, String cityName) {
    }

    public record AddAreas(List<String> pincodes, List<UUID> cityIds) {
    }

    public record AddedAreas(int added, int alreadyThere, List<String> unknownPincodes) {
    }

    public record EventView(UUID id, String awb, String event, Instant occurredAt, String state, int attempts,
                            Integer lastHttpStatus, String lastError, Instant sentAt, Instant nextAttemptAt) {
    }

    // ------------------------------------------------------------------ settings

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public SettingsView settings(UUID customerId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Customer c = customer(companyId, customerId);
        PartnerApiSettings s = settingsRepository.findForCustomer(companyId, customerId).orElse(null);
        long pincodes = areas.count(companyId, customerId);
        if (s == null) {
            String prefix = defaultPrefix(c);
            return new SettingsView(customerId, c.getCustomerCode(), c.displayName(), false, false, null, prefix, 1,
                    PartnerApiService.awbOf(prefix, 1), null, false, false, pincodes);
        }
        return new SettingsView(customerId, c.getCustomerCode(), c.displayName(), true, s.isEnabled(), s.getBookingBranchId(),
                s.getAwbPrefix(), s.getAwbNext(), PartnerApiService.awbOf(s.getAwbPrefix(), s.getAwbNext()), s.getWebhookUrl(),
                s.isWebhookEnabled(), s.getWebhookSecret() != null, pincodes);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public SettingsView save(UUID customerId, SaveSettings in) {
        UUID companyId = CompanyContext.requireCompanyId();
        Customer c = customer(companyId, customerId);
        PartnerApiSettings s = settingsRepository.findForCustomer(companyId, customerId).orElseGet(() -> {
            PartnerApiSettings n = PartnerApiSettings.builder().customerId(customerId).awbPrefix(defaultPrefix(c)).build();
            n.setCompanyId(companyId);
            return n;
        });
        if (in.bookingBranchId() != null) {
            branchService.getById(in.bookingBranchId());
            s.setBookingBranchId(in.bookingBranchId());
        }
        if (s.getBookingBranchId() == null) throw new BusinessRuleException("Pick the branch API bookings are booked at (the pickup hub).");
        if (in.awbPrefix() != null) {
            String prefix = in.awbPrefix().trim().toUpperCase(Locale.ROOT);
            if (!prefix.matches("[A-Z0-9]{2,12}")) throw new BusinessRuleException("AWB prefix: 2 to 12 letters or digits.");
            settingsRepository.findByPrefix(companyId, prefix).filter(o -> !o.getId().equals(s.getId())).ifPresent(o -> {
                throw new BusinessRuleException("AWB prefix " + prefix + " is used by another customer.");
            });
            s.setAwbPrefix(prefix);
        }
        if (in.awbNext() != null) {
            if (in.awbNext() < 1) throw new BusinessRuleException("The next AWB number must be 1 or more.");
            if (s.getId() != null && in.awbNext() < s.getAwbNext()) {
                throw new BusinessRuleException("The next AWB number cannot go back (now " + s.getAwbNext() + ").");
            }
            s.setAwbNext(in.awbNext());
        }
        if (in.webhookUrl() != null) {
            String url = in.webhookUrl().trim();
            if (url.isEmpty()) {
                s.setWebhookUrl(null);
            } else {
                try {
                    PartnerWebhooks.PartnerUrls.check(url);
                } catch (IllegalArgumentException e) {
                    throw new BusinessRuleException("Status update URL: " + e.getMessage());
                }
                s.setWebhookUrl(url);
            }
        }
        if (in.webhookEnabled() != null) s.setWebhookEnabled(in.webhookEnabled());
        if (s.isWebhookEnabled() && (s.getWebhookUrl() == null || s.getWebhookSecret() == null)) {
            throw new BusinessRuleException("To send status updates, set the URL and create the signing secret first.");
        }
        if (in.enabled() != null) s.setEnabled(in.enabled());
        settingsRepository.save(s);
        auditService.record(AuditAction.CUSTOMER_UPDATED, "Customer", customerId,
                Map.of("partnerApi", "settings", "enabled", s.isEnabled(), "webhookEnabled", s.isWebhookEnabled()));
        return settings(customerId);
    }

    /** A new status-update signing secret, shown once (the partner checks our X-OCCPL-Signature with it). */
    @Transactional
    @PreAuthorize(ADMIN)
    public String newWebhookSecret(UUID customerId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PartnerApiSettings s = settingsRepository.findForCustomer(companyId, customerId)
                .orElseThrow(() -> new BusinessRuleException("Save the API settings first."));
        String secret = "whsec_" + random(40);
        s.setWebhookSecret(secret);
        settingsRepository.save(s);
        auditService.record(AuditAction.CUSTOMER_UPDATED, "Customer", customerId, Map.of("partnerApi", "webhook secret replaced"));
        return secret;
    }

    // ------------------------------------------------------------------ keys

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<KeyView> keys(UUID customerId) {
        UUID companyId = CompanyContext.requireCompanyId();
        customer(companyId, customerId);
        return keys.findForCustomer(companyId, customerId).stream().map(PartnerAdminService::view).toList();
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public CreatedKey createKey(UUID customerId, String name) {
        UUID companyId = CompanyContext.requireCompanyId();
        Customer c = customer(companyId, customerId);
        settingsRepository.findForCustomer(companyId, customerId)
                .orElseThrow(() -> new BusinessRuleException("Save the API settings (pickup hub, AWB prefix) first."));
        String label = name == null || name.isBlank() ? c.displayName() : name.trim();
        if (label.length() > 100) label = label.substring(0, 100);
        String secret = "sk_" + random(40);
        PartnerApiKey k = PartnerApiKey.builder().customerId(customerId).name(label).accessKey("ak_" + random(24)).secret(secret).build();
        k.setCompanyId(companyId);
        keys.save(k);
        auditService.record(AuditAction.CUSTOMER_UPDATED, "Customer", customerId,
                Map.of("partnerApi", "key created", "accessKey", k.getAccessKey()));
        return new CreatedKey(view(k), secret);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public KeyView revokeKey(UUID customerId, UUID keyId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PartnerApiKey k = keys.findById(keyId).filter(x -> x.getCompanyId().equals(companyId) && x.getCustomerId().equals(customerId))
                .orElseThrow(() -> new ResourceNotFoundException("Key", keyId));
        if (k.isActive()) {
            k.setStatus("REVOKED");
            k.setRevokedAt(Instant.now());
            keys.save(k);
            auditService.record(AuditAction.CUSTOMER_UPDATED, "Customer", customerId,
                    Map.of("partnerApi", "key revoked", "accessKey", k.getAccessKey()));
        }
        return view(k);
    }

    // ------------------------------------------------------------------ serviceable areas

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<AreaView> areas(UUID customerId) {
        UUID companyId = CompanyContext.requireCompanyId();
        customer(companyId, customerId);
        List<PartnerServiceableArea> list = areaRepository.findForCustomer(companyId, customerId);
        Map<UUID, String> cityNames = cityNames(list.stream().map(PartnerServiceableArea::getCityId).filter(java.util.Objects::nonNull).toList());
        return list.stream().map(a -> new AreaView(a.getId(), a.getKind(), a.getPincode(), a.getCityId(),
                a.getCityId() == null ? null : cityNames.get(a.getCityId()))).toList();
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public AddedAreas addAreas(UUID customerId, AddAreas in) {
        UUID companyId = CompanyContext.requireCompanyId();
        customer(companyId, customerId);
        List<PartnerServiceableArea> current = areaRepository.findForCustomer(companyId, customerId);
        Set<String> havePins = new java.util.HashSet<>();
        Set<UUID> haveCities = new java.util.HashSet<>();
        current.forEach(a -> { if (a.getPincode() != null) havePins.add(a.getPincode()); if (a.getCityId() != null) haveCities.add(a.getCityId()); });
        int added = 0, there = 0;
        List<String> unknown = new ArrayList<>();
        Set<String> pins = new LinkedHashSet<>();
        if (in.pincodes() != null) for (String p : in.pincodes()) if (p != null && !p.isBlank()) pins.add(p.replaceAll("\\s", ""));
        Set<String> known = knownPincodes(pins);
        for (String p : pins) {
            if (!p.matches("[1-9][0-9]{5}") || !known.contains(p)) { unknown.add(p); continue; }
            if (!havePins.add(p)) { there++; continue; }
            PartnerServiceableArea a = PartnerServiceableArea.builder().customerId(customerId).kind("PINCODE").pincode(p).build();
            a.setCompanyId(companyId);
            areaRepository.save(a);
            added++;
        }
        if (in.cityIds() != null) {
            Map<UUID, String> names = cityNames(in.cityIds());
            for (UUID city : new LinkedHashSet<>(in.cityIds())) {
                if (city == null || !names.containsKey(city)) continue;
                if (!haveCities.add(city)) { there++; continue; }
                PartnerServiceableArea a = PartnerServiceableArea.builder().customerId(customerId).kind("CITY").cityId(city).build();
                a.setCompanyId(companyId);
                areaRepository.save(a);
                added++;
            }
        }
        if (added > 0) {
            auditService.record(AuditAction.CUSTOMER_UPDATED, "Customer", customerId, Map.of("partnerApi", "areas added", "count", added));
        }
        return new AddedAreas(added, there, unknown);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public void removeArea(UUID customerId, UUID areaId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PartnerServiceableArea a = areaRepository.findById(areaId)
                .filter(x -> x.getCompanyId().equals(companyId) && x.getCustomerId().equals(customerId))
                .orElseThrow(() -> new ResourceNotFoundException("Area", areaId));
        areaRepository.delete(a);
    }

    // ------------------------------------------------------------------ status updates

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<EventView> events(UUID customerId, int limit) {
        UUID companyId = CompanyContext.requireCompanyId();
        customer(companyId, customerId);
        List<PartnerWebhookEvent> list = events.recent(companyId, customerId, PageRequest.of(0, Math.max(1, Math.min(limit, 500))));
        Map<UUID, String> awbs = new HashMap<>();
        return list.stream().map(e -> new EventView(e.getId(), awbs.computeIfAbsent(e.getShipmentId(),
                id -> shipments.findByIdWithinCompany(id, companyId).map(s -> s.getShipmentNumber()).orElse(null)),
                e.getEventType(), e.getOccurredAt(), e.getState(), e.getAttempts(), e.getLastHttpStatus(), e.getLastError(),
                e.getSentAt(), e.getNextAttemptAt())).toList();
    }

    @PreAuthorize(ADMIN)
    public PartnerWebhooks.Attempt resend(UUID customerId, UUID eventId) {
        UUID companyId = CompanyContext.requireCompanyId();
        events.findById(eventId).filter(e -> e.getCompanyId().equals(companyId) && e.getCustomerId().equals(customerId))
                .orElseThrow(() -> new ResourceNotFoundException("Update", eventId));
        return webhooks.send(eventId, true);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public PartnerWebhooks.Attempt test(UUID customerId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Customer c = customer(companyId, customerId);
        PartnerApiSettings s = settingsRepository.findForCustomer(companyId, customerId)
                .orElseThrow(() -> new BusinessRuleException("Save the API settings first."));
        if (s.getWebhookUrl() == null || s.getWebhookSecret() == null) {
            throw new BusinessRuleException("Set the status update URL and create the signing secret first.");
        }
        return webhooks.test(s.getWebhookUrl(), s.getWebhookSecret(), c.displayName());
    }

    // ------------------------------------------------------------------ helpers

    private Customer customer(UUID companyId, UUID customerId) {
        return customers.findActiveBusinessCustomer(companyId, customerId)
                .orElseThrow(() -> new BusinessRuleException("API access is only for an active business customer."));
    }

    private static String defaultPrefix(Customer c) {
        String code = c.getCustomerCode() == null ? "" : c.getCustomerCode().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return code.length() >= 2 ? (code.length() > 12 ? code.substring(0, 12) : code) : "API";
    }

    private static KeyView view(PartnerApiKey k) {
        return new KeyView(k.getId(), k.getName(), k.getAccessKey(), k.getStatus(), k.getCreatedAt(), k.getLastUsedAt(), k.getRevokedAt());
    }

    private static String random(int length) {
        StringBuilder b = new StringBuilder(length);
        for (int i = 0; i < length; i++) b.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        return b.toString();
    }

    private Set<String> knownPincodes(Set<String> pins) {
        Set<String> out = new java.util.HashSet<>();
        if (pins.isEmpty()) return out;
        for (Object o : em.createNativeQuery("SELECT code FROM master_pincodes WHERE deleted = 0 AND code IN (:p)")
                .setParameter("p", new ArrayList<>(pins)).getResultList()) out.add(o.toString());
        return out;
    }

    private Map<UUID, String> cityNames(List<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        if (ids == null || ids.isEmpty()) return out;
        List<byte[]> bytes = ids.stream().filter(java.util.Objects::nonNull).map(TimeOrderedUuid::toBytes).toList();
        if (bytes.isEmpty()) return out;
        for (Object row : em.createNativeQuery("SELECT id, name FROM master_cities WHERE deleted = 0 AND id IN (:ids)")
                .setParameter("ids", bytes).getResultList()) {
            Object[] r = (Object[]) row;
            out.put(TimeOrderedUuid.fromBytes((byte[]) r[0]), r[1].toString());
        }
        return out;
    }
}
