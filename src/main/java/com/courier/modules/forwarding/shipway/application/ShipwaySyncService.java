package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.customerportal.integrations.application.CourierCatalog;
import com.courier.modules.customerportal.integrations.application.CourierCredentials;
import com.courier.modules.customerportal.integrations.application.CourierCredentials.ShipwayAccount;
import com.courier.modules.customerportal.integrations.domain.CourierIntegrationRepository;
import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.PushOrder;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.PushResult;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayException;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.ForwardedRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Keeps a company's co-loader shipments in step with Shipway: registers each forwarding number (with the office's contact,
 * never the receiver's), asks Shipway about the ones due (each about once an hour, at most {@link #MAX_CALLS} per run) and
 * hands every answer to {@link ShipwayStatusApplier}. Runs as {@link ShipwayActor}; one call per shipment, never a
 * transaction around a call to Shipway.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipwaySyncService {

    static final int MAX_CALLS = 300;
    static final int PUSH_BATCH = 100;
    static final Duration TRACK_FOR = Duration.ofDays(30);

    private final CourierCredentials credentials;
    private final CourierIntegrationRepository integrations;
    private final ShipwayClient client;
    private final ShipwayTrackingRepository trackings;
    private final DeliveryAssignmentRepository assignments;
    private final CoLoaderRepository coLoaders;
    private final BranchRepository branches;
    private final CompanyRepository companies;
    private final ShipwayStatusApplier applier;

    /** Companies with Shipway switched on, for the job. */
    public List<UUID> enabledCompanies() {
        return integrations.findEnabledCompanies(CourierCatalog.SHIPWAY);
    }

    /** One run for one company: register new / changed forwarding numbers, then ask about the due ones. Returns the calls made. */
    public int syncCompany(UUID companyId, Instant now) {
        ShipwayAccount account = credentials.shipway(companyId);
        if (!account.enabled()) {
            return 0;
        }
        return ShipwayActor.run(companyId, () -> {
            Prepared p = prepare(companyId, account, now);
            if (p == null) {
                return 0;
            }
            return ask(companyId, account, p, trackings.findDue(companyId, now, PageRequest.of(0, MAX_CALLS)), now);
        });
    }

    /** Check now: asks Shipway at once about every tracked shipment of one DRS. Returns the calls made. */
    public int checkDrs(UUID companyId, String drsNumber, Instant now) {
        ShipwayAccount account = credentials.shipway(companyId);
        if (!account.enabled()) {
            throw new com.courier.shared.exception.BusinessRuleException("Connect Shipway in Courier Integrations first.");
        }
        return ShipwayActor.run(companyId, () -> {
            Prepared p = prepare(companyId, account, now);
            if (p == null) {
                return 0;
            }
            List<ShipwayTracking> rows = p.open.values().stream()
                    .filter(t -> t.getRegisteredAt() != null && t.getStoppedReason() == null)
                    .filter(t -> drsNumber != null && drsNumber.equals(p.candidates.get(t.getShipmentId()).drsNumber()))
                    .limit(MAX_CALLS)
                    .toList();
            return ask(companyId, account, p, rows, now);
        });
    }

    private record Prepared(Map<UUID, ForwardedRow> candidates, Map<UUID, CoLoader> coLoaders, Map<UUID, ShipwayTracking> open) {
    }

    /** Brings the tracking rows in line with today's DRS rows and registers what Shipway does not know yet; null if credentials failed. */
    private Prepared prepare(UUID companyId, ShipwayAccount account, Instant now) {
        Map<UUID, ForwardedRow> candidates = assignments.findOpenCoLoaderForwarded(companyId).stream()
                .collect(Collectors.toMap(ForwardedRow::shipmentId, Function.identity(), (a, b) -> a));
        Map<UUID, CoLoader> byId = coLoaders.list(companyId, true).stream()
                .collect(Collectors.toMap(CoLoader::getId, Function.identity()));
        Map<UUID, ShipwayTracking> rows = new HashMap<>();
        if (!candidates.isEmpty()) {
            trackings.findByShipmentIds(companyId, candidates.keySet()).forEach(t -> rows.put(t.getShipmentId(), t));
        }
        for (ShipwayTracking t : trackings.findOpen(companyId)) {
            if (!candidates.containsKey(t.getShipmentId())) {
                stop(t, "STAFF_UPDATED");
            }
        }

        List<ShipwayTracking> toPush = new ArrayList<>();
        for (ForwardedRow c : candidates.values()) {
            CoLoader co = byId.get(c.coLoaderId());
            Integer carrier = co == null ? null : co.getShipwayCarrierId();
            ShipwayTracking t = rows.get(c.shipmentId());
            String awb = c.forwarderNumber().trim();
            if (carrier == null) {
                if (t != null && t.getStoppedReason() == null) {
                    stop(t, "NO_COURIER");
                }
                continue;
            }
            if (t == null) {
                t = new ShipwayTracking();
                t.setShipmentId(c.shipmentId());
                reset(t, awb, carrier, c.shipmentNumber());
                rows.put(c.shipmentId(), t);
            } else if (!awb.equals(t.getAwb()) || !carrier.equals(t.getCarrierId()) || "NO_COURIER".equals(t.getStoppedReason())) {
                reset(t, awb, carrier, c.shipmentNumber());
            } else if (t.getStoppedReason() != null) {
                continue;
            } else if (t.getRegisteredAt() != null && t.getRegisteredAt().plus(TRACK_FOR).isBefore(now)) {
                stop(t, "EXPIRED");
                continue;
            }
            if (t.getRegisteredAt() == null) {
                toPush.add(t);
            }
        }
        try {
            push(companyId, account, toPush, candidates, now);
        } catch (ShipwayException e) {
            if (e.credentials()) {
                credentialsRefused(companyId, e);
                return null;
            }
            log.warn("Shipway push for company {} failed: {}", companyId, e.getMessage());
            toPush.forEach(t -> {
                t.setPushError(cut(e.getMessage()));
                trackings.save(t);
            });
        }
        Map<UUID, ShipwayTracking> open = new HashMap<>();
        rows.values().stream().filter(t -> t.getStoppedReason() == null).forEach(t -> open.put(t.getShipmentId(), t));
        return new Prepared(candidates, byId, open);
    }

    private void push(UUID companyId, ShipwayAccount account, List<ShipwayTracking> toPush, Map<UUID, ForwardedRow> candidates,
                      Instant now) {
        if (toPush.isEmpty()) {
            return;
        }
        Company company = companies.findById(companyId).orElse(null);
        for (int from = 0; from < toPush.size(); from += PUSH_BATCH) {
            List<ShipwayTracking> batch = toPush.subList(from, Math.min(from + PUSH_BATCH, toPush.size()));
            List<PushOrder> orders = batch.stream().map(t -> order(companyId, t, candidates.get(t.getShipmentId()), company)).toList();
            Map<String, PushResult> results = client.push(account, orders).stream()
                    .filter(r -> r.orderId() != null)
                    .collect(Collectors.toMap(PushResult::orderId, Function.identity(), (a, b) -> a));
            for (ShipwayTracking t : batch) {
                PushResult r = results.get(t.getOrderId());
                if (r != null && r.ok()) {
                    t.setRegisteredAt(now);
                    t.setNextCheckAt(now);
                    t.setPushError(null);
                } else {
                    t.setPushError(cut(r == null ? "Shipway did not answer for this shipment." : "Shipway: " + r.message()));
                }
                trackings.save(t);
            }
        }
    }

    private PushOrder order(UUID companyId, ShipwayTracking t, ForwardedRow c, Company company) {
        Branch branch = c.deliveryBranchId() == null ? null
                : branches.findByIdWithinCompany(c.deliveryBranchId(), companyId).orElse(null);
        String phone = firstNonBlank(branch == null ? null : branch.getMobile(), company == null ? null : company.getMobile());
        String email = firstNonBlank(branch == null ? null : branch.getEmail(), company == null ? null : company.getEmail());
        String name = c.receiverName() == null || c.receiverName().isBlank() ? "Customer" : c.receiverName().trim();
        int space = name.indexOf(' ');
        String first = space < 0 ? name : name.substring(0, space);
        String last = space < 0 ? "." : name.substring(space + 1).trim();
        return new PushOrder(t.getOrderId(), t.getCarrierId(), t.getAwb(), first, last, email == null ? "" : email,
                phone == null ? "" : phone, "Parcel", company == null || company.getCompanyName() == null ? ""
                : company.getCompanyName().length() > 35 ? company.getCompanyName().substring(0, 35) : company.getCompanyName());
    }

    private int ask(UUID companyId, ShipwayAccount account, Prepared p, List<ShipwayTracking> due, Instant now) {
        int calls = 0;
        for (ShipwayTracking t : due) {
            ForwardedRow c = p.candidates.get(t.getShipmentId());
            if (c == null || t.getStoppedReason() != null) {
                continue;
            }
            CoLoader co = p.coLoaders.get(c.coLoaderId());
            calls++;
            try {
                ShipwayClient.Track track = client.track(account, t.getOrderId());
                applier.apply(t, track, co == null ? null : co.getShipwayCarrierName(), c.coLoaderId(), now);
            } catch (ShipwayException e) {
                if (e.credentials()) {
                    credentialsRefused(companyId, e);
                    return calls;
                }
                t.setPushError(cut(e.getMessage()));
                t.setNextCheckAt(now.plus(ShipwayStatusApplier.RECHECK));
                trackings.save(t);
            } catch (RuntimeException e) {
                log.warn("Shipway update of shipment {} failed: {}", t.getShipmentId(), e.getClass().getSimpleName());
                t.setPushError(cut("Could not be updated: " + e.getClass().getSimpleName()));
                t.setNextCheckAt(now.plus(ShipwayStatusApplier.RECHECK));
                trackings.save(t);
            }
        }
        return calls;
    }

    private void credentialsRefused(UUID companyId, ShipwayException e) {
        log.warn("Shipway refused the credentials of company {}; its Shipway run stops", companyId);
        integrations.findByProvider(companyId, CourierCatalog.SHIPWAY).ifPresent(i -> {
            i.setLastTestOk(false);
            i.setLastTestedAt(Instant.now());
            i.setLastTestMessage(cut(e.getMessage()));
            integrations.save(i);
        });
    }

    private static void reset(ShipwayTracking t, String awb, Integer carrier, String orderId) {
        t.setAwb(awb.length() > 80 ? awb.substring(0, 80) : awb);
        t.setCarrierId(carrier);
        t.setOrderId(orderId);
        t.setRegisteredAt(null);
        t.setStatusCode(null);
        t.setStatusText(null);
        t.setStatusAt(null);
        t.setCheckedAt(null);
        t.setNextCheckAt(null);
        t.setPushError(null);
        t.setOutcome(ShipwayOutcome.NONE);
        t.setStoppedReason(null);
    }

    private void stop(ShipwayTracking t, String reason) {
        t.setStoppedReason(reason);
        trackings.save(t);
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a.trim() : (b != null && !b.isBlank() ? b.trim() : null);
    }

    private static String cut(String v) {
        if (v == null) {
            return null;
        }
        return v.length() > 255 ? v.substring(0, 255) : v;
    }
}
