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
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Keeps a company's co-loader shipments in step with Shipway: registers each forwarding number (with the office's contact,
 * never the receiver's), asks Shipway about the ones due (each about once an hour, at most {@link #MAX_CALLS} per run) and
 * hands every answer to {@link ShipwayStatusApplier}. The courier is the one linked to the co-loader or delivery user, else
 * the one it is named after ({@link ShipwayCourierMatcher}). Runs as {@link ShipwayActor}; one call per shipment, never a
 * transaction around a call to Shipway.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipwaySyncService {

    static final int MAX_CALLS = 300;
    static final int PUSH_BATCH = 100;
    static final Duration TRACK_FOR = Duration.ofDays(30);
    /** Shipway down or unreachable: a company's run stops after this many failures in a row. */
    static final int MAX_FAILURES_IN_A_ROW = 3;

    private final CourierCredentials credentials;
    private final CourierIntegrationRepository integrations;
    private final ShipwayClient client;
    private final ShipwayTrackingRepository trackings;
    private final DeliveryAssignmentRepository assignments;
    private final CoLoaderRepository coLoaders;
    private final BranchRepository branches;
    private final CompanyRepository companies;
    private final ShipwayStatusApplier applier;
    private final com.courier.modules.forwarding.shipway.domain.ShipwayUserCourierRepository userCouriers;
    private final com.courier.modules.auth.domain.UserRepository users;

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

    /** The Shipway courier a candidate row is handed to: its co-loader's, or its delivery user's. */
    private record Courier(Integer carrierId, String name) {
    }

    private record Prepared(Map<UUID, ForwardedRow> candidates, Map<UUID, Courier> couriers, Map<UUID, ShipwayTracking> open) {
    }

    /** Brings the tracking rows in line with today's DRS rows and registers what Shipway does not know yet; null if credentials failed. */
    private Prepared prepare(UUID companyId, ShipwayAccount account, Instant now) {
        Map<UUID, com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier> byUser = userCouriers
                .findAllWithinCompany(companyId).stream()
                .collect(Collectors.toMap(com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier::getUserId,
                        Function.identity(), (a, b) -> a));
        Map<UUID, CoLoader> byId = coLoaders.list(companyId, true).stream()
                .collect(Collectors.toMap(CoLoader::getId, Function.identity()));
        List<ShipwayTracking> openRows = trackings.findOpen(companyId);
        Map<UUID, ForwardedRow> candidates = java.util.stream.Stream.concat(
                        assignments.findOpenCoLoaderForwarded(companyId).stream(),
                        assignments.findOpenUserForwarded(companyId).stream())
                .collect(Collectors.toMap(ForwardedRow::shipmentId, Function.identity(), (a, b) -> a));
        Map<UUID, Courier> byHolder = new HashMap<>();
        Map<UUID, String> unlinked = new HashMap<>();
        for (ForwardedRow c : candidates.values()) {
            CoLoader co = c.coLoaderId() == null ? null : byId.get(c.coLoaderId());
            var m = c.coLoaderId() != null ? null : byUser.get(c.deliveryUserId());
            if (co != null && co.getShipwayCarrierId() != null) {
                byHolder.put(holder(c), new Courier(co.getShipwayCarrierId(), co.getShipwayCarrierName()));
            } else if (m != null) {
                byHolder.put(holder(c), new Courier(m.getCarrierId(), m.getCarrierName()));
            } else {
                unlinked.put(holder(c), co == null ? null : co.getName());
            }
        }
        boolean matched = true;
        if (!unlinked.isEmpty()) {
            try {
                matched = matchByName(companyId, account, unlinked, byHolder);
            } catch (ShipwayException e) {
                if (e.credentials()) {
                    credentialsRefused(companyId, e);
                    return null;
                }
                log.warn("Shipway courier list for company {} failed: {}", companyId, e.getMessage());
                matched = false;
            }
        }
        Map<UUID, Courier> couriers = new HashMap<>();
        candidates.values().forEach(c -> couriers.put(c.shipmentId(), byHolder.getOrDefault(holder(c), new Courier(null, null))));
        Map<UUID, ShipwayTracking> rows = new HashMap<>();
        if (!candidates.isEmpty()) {
            trackings.findByShipmentIds(companyId, candidates.keySet()).forEach(t -> rows.put(t.getShipmentId(), t));
        }
        for (ShipwayTracking t : openRows) {
            if (!candidates.containsKey(t.getShipmentId())) {
                stop(t, "STAFF_UPDATED");
            }
        }

        List<ShipwayTracking> toPush = new ArrayList<>();
        for (ForwardedRow c : candidates.values()) {
            Integer carrier = couriers.get(c.shipmentId()).carrierId();
            ShipwayTracking t = rows.get(c.shipmentId());
            String awb = c.forwarderNumber().replaceAll("\\s+", "");
            UUID assignee = holder(c);
            // Given to someone else (another co-loader or user) since it was registered.
            boolean moved = t != null && t.getAssigneeId() != null && !t.getAssigneeId().equals(assignee);
            if (carrier == null && !matched && t != null && !moved) {
                // The courier list could not be read this time: a row matched by name earlier keeps its courier.
                carrier = t.getCarrierId();
                couriers.put(c.shipmentId(), new Courier(carrier, t.getCourier()));
            }
            if (carrier == null) {
                if (t != null && t.getStoppedReason() == null) {
                    stop(t, moved ? "STAFF_UPDATED" : "NO_COURIER");
                }
                continue;
            }
            if (t == null) {
                t = new ShipwayTracking();
                t.setShipmentId(c.shipmentId());
                reset(t, awb, carrier, c.shipmentNumber(), c.drsNumber(), assignee);
                rows.put(c.shipmentId(), t);
            } else if (moved || !awb.equals(t.getAwb() == null ? null : t.getAwb().replaceAll("\\s+", ""))
                    || !carrier.equals(t.getCarrierId())
                    || (t.getStoppedReason() != null && !Objects.equals(c.drsNumber(), t.getDrsNumber()))) {
                // New holder, AWB or courier, or put back on a new DRS: a fresh order id so Shipway cannot keep the old AWB.
                reset(t, awb, carrier, nextOrderId(t.getOrderId(), c.shipmentNumber()), c.drsNumber(), assignee);
            } else if ("NO_COURIER".equals(t.getStoppedReason())) {
                reset(t, awb, carrier, t.getOrderId(), c.drsNumber(), assignee);
            } else if (t.getAssigneeId() == null) {
                t.setAssigneeId(assignee); // a row from before V266
            }
            String courierName = couriers.get(c.shipmentId()).name();
            if (courierName != null && !courierName.isBlank() && t.getStoppedReason() == null
                    && !courierName.equals(t.getCourier())) {
                // The mapped courier's name, so the report shows it before Shipway sends a first status.
                t.setCourier(courierName.length() > 80 ? courierName.substring(0, 80) : courierName);
            }
            if (t.getStoppedReason() != null) {
                continue;
            } else if (t.getRegisteredAt() != null && t.getRegisteredAt().plus(TRACK_FOR).isBefore(now)) {
                stop(t, "EXPIRED");
                continue;
            }
            if (t.getRegisteredAt() == null) {
                toPush.add(t);
            }
        }
        java.util.Set<UUID> pushed = new java.util.HashSet<>();
        try {
            push(companyId, account, toPush, candidates, rows, pushed, now);
        } catch (ShipwayException e) {
            if (e.credentials()) {
                credentialsRefused(companyId, e);
                return null;
            }
            log.warn("Shipway push for company {} failed: {}", companyId, e.getMessage());
            for (ShipwayTracking t : toPush) {
                if (!pushed.contains(t.getShipmentId())) {
                    t.setPushError(cut(e.getMessage()));
                    rows.put(t.getShipmentId(), trackings.save(t));
                }
            }
        }
        Map<UUID, ShipwayTracking> open = new HashMap<>();
        rows.values().stream().filter(t -> t.getStoppedReason() == null).forEach(t -> open.put(t.getShipmentId(), t));
        return new Prepared(candidates, couriers, open);
    }

    /** The co-loader or delivery user the row was given to. */
    private static UUID holder(ForwardedRow c) {
        return c.coLoaderId() != null ? c.coLoaderId() : c.deliveryUserId();
    }

    /** Adds the courier each unlinked holder is named after (users come without a name); false when Shipway's list came back empty. */
    private boolean matchByName(UUID companyId, ShipwayAccount account, Map<UUID, String> unlinked, Map<UUID, Courier> byHolder) {
        List<ShipwayClient.Carrier> carriers = client.carriers(account);
        if (carriers.isEmpty()) {
            return false;
        }
        users.findAllById(unlinked.keySet()).stream().filter(u -> companyId.equals(u.getCompanyId()))
                .forEach(u -> unlinked.put(u.getId(), u.displayName()));
        String own = companies.findById(companyId).map(Company::getCompanyName).orElse(null);
        unlinked.forEach((id, name) -> {
            ShipwayClient.Carrier k = ShipwayCourierMatcher.match(name, carriers, own);
            if (k != null) {
                byHolder.put(id, new Courier(k.id(), k.name()));
            }
        });
        return true;
    }

    /** Registers the rows; every row saved is replaced in {@code rows} by the instance save returned (fresh version). */
    private void push(UUID companyId, ShipwayAccount account, List<ShipwayTracking> toPush, Map<UUID, ForwardedRow> candidates,
                      Map<UUID, ShipwayTracking> rows, java.util.Set<UUID> pushed, Instant now) {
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
                rows.put(t.getShipmentId(), trackings.save(t));
                pushed.add(t.getShipmentId());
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
        int failuresInARow = 0;
        for (ShipwayTracking t : due) {
            if (failuresInARow >= MAX_FAILURES_IN_A_ROW) {
                log.warn("Shipway failed {} times in a row for company {}; this run stops", failuresInARow, companyId);
                return calls;
            }
            ForwardedRow c = p.candidates.get(t.getShipmentId());
            if (c == null || t.getStoppedReason() != null) {
                continue;
            }
            Courier courier = p.couriers.get(c.shipmentId());
            calls++;
            try {
                ShipwayClient.Track track = client.track(account, t.getOrderId());
                failuresInARow = 0;
                applier.apply(t, track, courier == null ? null : courier.name(), c.coLoaderId(), c.deliveryUserId(), now);
            } catch (ShipwayException e) {
                if (e.credentials()) {
                    credentialsRefused(companyId, e);
                    return calls;
                }
                failuresInARow++;
                retryLater(t, e.getMessage(), now);
            } catch (RuntimeException e) {
                log.warn("Shipway update of shipment {} failed: {}", t.getShipmentId(), e.getClass().getSimpleName());
                retryLater(t, "Could not be updated: " + e.getClass().getSimpleName(), now);
            }
        }
        return calls;
    }

    /** Saves the error and asks again in an hour; a row changed meanwhile (version conflict) is left to the next run. */
    private void retryLater(ShipwayTracking t, String error, Instant now) {
        t.setPushError(cut(error));
        t.setNextCheckAt(now.plus(ShipwayStatusApplier.RECHECK));
        try {
            trackings.save(t);
        } catch (RuntimeException e) {
            log.warn("Shipway row of shipment {} could not be saved: {}", t.getShipmentId(), e.getClass().getSimpleName());
        }
    }

    /** OC1001, then OC1001-2, OC1001-3…: Shipway keys a shipment by order id, so a new AWB needs a new one. */
    static String nextOrderId(String previous, String shipmentNumber) {
        int n = 2;
        if (previous != null && previous.startsWith(shipmentNumber + "-")) {
            try {
                n = Integer.parseInt(previous.substring(shipmentNumber.length() + 1)) + 1;
            } catch (NumberFormatException ignored) {
                n = 2;
            }
        }
        String suffix = "-" + n;
        String base = shipmentNumber.length() + suffix.length() > 40 ? shipmentNumber.substring(0, 40 - suffix.length()) : shipmentNumber;
        return base + suffix;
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

    private static void reset(ShipwayTracking t, String awb, Integer carrier, String orderId, String drsNumber, UUID assignee) {
        t.setAssigneeId(assignee);
        t.setDrsNumber(drsNumber == null || drsNumber.length() <= 60 ? drsNumber : drsNumber.substring(0, 60));
        t.setAwb(awb.length() > 80 ? awb.substring(0, 80) : awb);
        t.setCarrierId(carrier);
        t.setOrderId(orderId);
        t.setRegisteredAt(null);
        t.setStatusCode(null);
        t.setStatusText(null);
        t.setStatusAt(null);
        t.setLocation(null);
        t.setExpectedOn(null);
        t.setTrackingUrl(null);
        t.setScans(null);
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
