package com.courier.modules.coloaderlane.application;

import com.courier.modules.coloaderlane.application.LaneTripQueries.TripRow;
import com.courier.modules.coloaderlane.domain.CoLoaderLane;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneOption;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneOptionRepository;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneRepository;
import com.courier.modules.coloaderlane.domain.LaneRateBasis;
import com.courier.modules.coloaderlane.domain.LaneSlot;
import com.courier.modules.coloaderlane.domain.LaneStatus;
import com.courier.modules.coloaderlane.domain.LaneType;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Lanes from one hub to another run by co-loaders: who carries, on what terms, whether the lane is proven, and how each
 * co-loader does. Trips and the scorecard come from the manifests that ran, nothing is typed in for them.
 */
@Service
@RequiredArgsConstructor
public class CoLoaderLaneService {

    private static final String READ = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "', '"
            + Roles.HUB_MANAGER + "')";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final int TRIAL_TRIPS = 5;
    /** A vehicle leaving up to this late still left on time. */
    private static final int DEPARTURE_GRACE_MINUTES = 30;
    /** Parcels not scanned in this long after the vehicle came in are short. */
    private static final Duration SCAN_IN_WITHIN = Duration.ofHours(24);
    private static final int MAX_DAYS = 365;
    private static final int MAX_TRIPS = 100;

    private final CoLoaderLaneRepository lanes;
    private final CoLoaderLaneOptionRepository options;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;
    private final LaneTripQueries queries;

    public record HubRef(UUID id, String name) {
    }

    /** The terms agreed with one co-loader. {@code departureDays} empty: every day. */
    public record Terms(UUID coLoaderId, LaneRateBasis rateBasis, BigDecimal rate, BigDecimal minKg, int transitDays,
                        String departsAt, Set<DayOfWeek> departureDays, String liability) {
    }

    /** {@code fromHubId} and {@code toHubId} are only read for a new lane. A null {@code backup} or {@code primary} removes it. */
    public record SaveLane(UUID fromHubId, UUID toHubId, LaneType laneType, LocalDate trialFrom, String notes, Terms primary,
                           Terms backup) {
    }

    /** {@code due}: trips that came in or should have by now. {@code claims}: debit notes for those trips, null unless admin. */
    public record Score(int trips, int leftOnTime, int due, int arrivedOnTime, int parcels, int shortParcels, int damaged,
                        Integer claims, BigDecimal claimAmount) {
    }

    /** {@code rate}, {@code liability} and {@code rateCard} (its trips will be priced) are null unless admin. */
    public record OptionView(UUID coLoaderId, String coLoaderName, boolean active, LaneRateBasis rateBasis, BigDecimal rate,
                             BigDecimal minKg, int transitDays, String departsAt, List<DayOfWeek> departureDays, String liability,
                             Boolean rateCard, Score score) {
    }

    /** {@code missing}: what stands between the lane and going live, or what is wrong with a live one. */
    public record LaneView(UUID id, HubRef from, HubRef to, LaneType laneType, LaneStatus status, LocalDate trialFrom,
                           LocalDate liveSince, int trialTrips, int trialTripsNeeded, List<String> missing, OptionView primary,
                           OptionView backup, String notes) {
    }

    /** {@code arrivedOnTime} null: still on the way and not late yet. */
    public record TripView(UUID manifestId, String manifestNumber, String coLoaderName, Instant departedAt, Instant arrivedAt,
                           boolean leftOnTime, Boolean arrivedOnTime, int parcels, int shortParcels, int damaged, Integer claims,
                           BigDecimal claimAmount) {
    }

    /** A lane as the franchise go-live step shows it: no rates. */
    public record RouteLane(String fromHub, LaneStatus status, String coLoader, Integer transitDays, String departsAt, int trialTrips,
                            int trialTripsNeeded) {
    }

    /** Co-loader lanes into the hub that serves a branch. {@code hub} null: the branch has no hub. */
    public record Route(String hub, boolean ready, List<RouteLane> lanes) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<LaneView> list(int days) {
        UUID companyId = CompanyContext.requireCompanyId();
        return views(companyId, lanes.findByCompanyId(companyId), null, days);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<TripView> trips(UUID id, int days) {
        UUID companyId = CompanyContext.requireCompanyId();
        load(id, companyId);
        Map<UUID, CoLoaderLaneOption> terms = options.findByCompanyIdAndLaneIdIn(companyId, List.of(id)).stream()
                .collect(Collectors.toMap(CoLoaderLaneOption::getCoLoaderId, Function.identity()));
        Map<UUID, CoLoader> names = coLoaderMap(companyId);
        Instant now = Instant.now();
        boolean admin = admin();
        return queries.trips(companyId, id, since(days)).stream().limit(MAX_TRIPS).map(t -> {
            Terms o = terms(terms.get(t.coLoaderId()));
            return new TripView(t.manifestId(), t.manifestNumber(), name(names, t.coLoaderId()), t.departedAt(), t.arrivedAt(),
                    leftOnTime(t, o), arrivedOnTime(t, o, now), t.parcels(), shortParcels(t, now), t.damaged(),
                    admin ? t.claims() : null, admin ? t.claimAmount() : null);
        }).toList();
    }

    /** Open to whoever works on franchise applications too, so it names no rates. */
    @Transactional(readOnly = true)
    @PreAuthorize(READ + " or hasAuthority('PARTNER_APPLICATION_READ')")
    public Route route(UUID branchId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Branch branch = branches.findByIdWithinCompany(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
        UUID hubId = branch.getBranchType() == BranchType.HUB ? branch.getId() : branch.getAssignedHubId();
        Branch hub = hubId == null ? null : branches.findByIdWithinCompany(hubId, companyId).orElse(null);
        if (hub == null) {
            return new Route(null, false, List.of());
        }
        List<RouteLane> into = views(companyId, lanes.findByCompanyIdAndToHubId(companyId, hubId), null, 1).stream()
                .sorted(Comparator.comparing(l -> l.status() != LaneStatus.LIVE))
                .map(l -> new RouteLane(l.from().name(), l.status(), l.primary() == null ? null : l.primary().coLoaderName(),
                        l.primary() == null ? null : l.primary().transitDays(), l.primary() == null ? null : l.primary().departsAt(),
                        l.trialTrips(), l.trialTripsNeeded()))
                .toList();
        return new Route(hub.getBranchName(), into.stream().anyMatch(l -> l.status() == LaneStatus.LIVE), into);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public LaneView create(SaveLane r) {
        UUID companyId = CompanyContext.requireCompanyId();
        if (r.fromHubId() == null || r.toHubId() == null) {
            throw new BusinessRuleException("Choose both hubs.");
        }
        if (r.fromHubId().equals(r.toHubId())) {
            throw new BusinessRuleException("A lane runs between two different hubs.");
        }
        Branch from = hub(r.fromHubId(), companyId);
        Branch to = hub(r.toHubId(), companyId);
        if (lanes.existsByCompanyIdAndFromHubIdAndToHubId(companyId, from.getId(), to.getId())) {
            throw new BusinessRuleException("There is already a lane from " + from.getBranchName() + " to " + to.getBranchName() + ".");
        }
        CoLoaderLane lane = new CoLoaderLane();
        lane.setCompanyId(companyId);
        lane.setFromHubId(from.getId());
        lane.setToHubId(to.getId());
        lane.setTrialFrom(today());
        return save(lane, r, companyId);
    }

    /** A live lane goes back to trial when its primary co-loader is replaced by one that was not on it. */
    @Transactional
    @PreAuthorize(ADMIN)
    public LaneView update(UUID id, SaveLane r) {
        UUID companyId = CompanyContext.requireCompanyId();
        return save(load(id, companyId), r, companyId);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public LaneView goLive(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        CoLoaderLane lane = load(id, companyId);
        if (lane.getStatus() == LaneStatus.LIVE) {
            throw new BusinessRuleException("This lane is already live.");
        }
        LaneView now = view(companyId, lane);
        if (!now.missing().isEmpty()) {
            throw new BusinessRuleException("Not ready to go live: " + String.join("; ", now.missing()) + ".");
        }
        lane.setStatus(LaneStatus.LIVE);
        lane.setLiveSince(today());
        lanes.saveAndFlush(lane);
        return view(companyId, lane);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public LaneView pause(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        CoLoaderLane lane = load(id, companyId);
        if (lane.getStatus() != LaneStatus.LIVE) {
            throw new BusinessRuleException("Only a live lane can be paused.");
        }
        lane.setStatus(LaneStatus.PAUSED);
        lane.setLiveSince(null);
        lanes.saveAndFlush(lane);
        return view(companyId, lane);
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public void delete(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        CoLoaderLane lane = load(id, companyId);
        UUID by = SecurityUtils.getCurrentUserId().orElse(null);
        for (CoLoaderLaneOption o : options.findByCompanyIdAndLaneIdIn(companyId, List.of(id))) {
            o.softDelete(by);
            options.save(o);
        }
        lane.softDelete(by);
        lanes.save(lane);
    }

    // ---------------------------------------------------------------- saving

    private LaneView save(CoLoaderLane lane, SaveLane r, UUID companyId) {
        if (r.primary() == null && r.backup() != null) {
            throw new BusinessRuleException("Choose the primary co-loader before the backup.");
        }
        if (r.primary() != null && r.backup() != null && r.primary().coLoaderId().equals(r.backup().coLoaderId())) {
            throw new BusinessRuleException("The backup must be a different co-loader.");
        }
        Map<LaneSlot, CoLoaderLaneOption> old = lane.getId() == null ? Map.of() : bySlot(lane.getId(), companyId);
        Set<UUID> before = old.values().stream().map(CoLoaderLaneOption::getCoLoaderId).collect(Collectors.toSet());
        LocalDate today = today();
        if (r.trialFrom() != null && !r.trialFrom().equals(lane.getTrialFrom())) {
            if (r.trialFrom().isAfter(today) || r.trialFrom().isBefore(today.minusDays(MAX_DAYS))) {
                throw new BusinessRuleException("Count trial trips from a day in the last year.");
            }
            lane.setTrialFrom(r.trialFrom());
        }
        if (lane.getStatus() != LaneStatus.TRIAL && (r.primary() == null || !before.contains(r.primary().coLoaderId()))) {
            lane.setStatus(LaneStatus.TRIAL);
            lane.setLiveSince(null);
            lane.setTrialFrom(today);
        }
        lane.setLaneType(r.laneType());
        lane.setNotes(clean(r.notes()));
        CoLoaderLane saved = lanes.saveAndFlush(lane);
        put(saved, LaneSlot.PRIMARY, r.primary(), old.get(LaneSlot.PRIMARY), before);
        put(saved, LaneSlot.BACKUP, r.backup(), old.get(LaneSlot.BACKUP), before);
        options.flush();
        return view(companyId, saved);
    }

    private void put(CoLoaderLane lane, LaneSlot slot, Terms t, CoLoaderLaneOption o, Set<UUID> before) {
        if (t == null) {
            if (o != null) {
                o.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
                options.save(o);
            }
            return;
        }
        CoLoader c = coLoaders.findWithinCompany(t.coLoaderId(), lane.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("CoLoader", t.coLoaderId()));
        // One that is on the lane already may stay after it is switched off, so that other terms can still be changed.
        if (!c.isActive() && !before.contains(c.getId())) {
            throw new BusinessRuleException("Co-loader " + c.getName() + " is switched off.");
        }
        CoLoaderLaneOption x = o == null ? new CoLoaderLaneOption() : o;
        if (o == null) {
            x.setCompanyId(lane.getCompanyId());
            x.setLaneId(lane.getId());
            x.setSlot(slot);
        }
        x.setCoLoaderId(c.getId());
        x.setRateBasis(t.rateBasis());
        x.setRate(t.rate());
        x.setMinKg(t.minKg());
        x.setTransitDays(t.transitDays());
        x.setDepartsAt(t.departsAt());
        x.setDepartureDays(t.departureDays() == null || t.departureDays().isEmpty() || t.departureDays().size() == 7 ? null
                : t.departureDays().stream().sorted().map(d -> d.name().substring(0, 3)).collect(Collectors.joining(",")));
        x.setLiability(clean(t.liability()));
        options.save(x);
    }

    private Branch hub(UUID id, UUID companyId) {
        Branch b = branches.findByIdWithinCompany(id, companyId).orElseThrow(() -> new ResourceNotFoundException("Branch", id));
        if (b.getBranchType() != BranchType.HUB || !b.isActive()) {
            throw new BusinessRuleException(b.getBranchName() + " is not an active hub.");
        }
        return b;
    }

    private CoLoaderLane load(UUID id, UUID companyId) {
        return lanes.findWithinCompany(id, companyId).orElseThrow(() -> new ResourceNotFoundException("CoLoaderLane", id));
    }

    // ---------------------------------------------------------------- reading

    private LaneView view(UUID companyId, CoLoaderLane lane) {
        return views(companyId, List.of(lane), lane.getId(), 90).get(0);
    }

    private List<LaneView> views(UUID companyId, List<CoLoaderLane> found, UUID only, int days) {
        if (found.isEmpty()) {
            return List.of();
        }
        LocalDate since = since(days);
        Map<UUID, List<TripRow>> trips = queries.trips(companyId, only, since).stream().collect(Collectors.groupingBy(TripRow::laneId));
        Map<UUID, List<CoLoaderLaneOption>> terms = options.findByCompanyIdAndLaneIdIn(companyId,
                found.stream().map(CoLoaderLane::getId).toList()).stream().collect(Collectors.groupingBy(CoLoaderLaneOption::getLaneId));
        Map<UUID, CoLoader> names = coLoaderMap(companyId);
        Map<UUID, String> hubs = branches.findAllById(found.stream().flatMap(l -> Stream.of(l.getFromHubId(), l.getToHubId())).distinct().toList())
                .stream().collect(Collectors.toMap(Branch::getId, Branch::getBranchName));
        boolean admin = admin();
        Set<UUID> carded = admin ? queries.withRateCard(companyId, today()) : Set.of();
        Instant now = Instant.now();
        Instant from = since.atStartOfDay(INDIA).toInstant();
        return found.stream().map(l -> {
            List<TripRow> all = trips.getOrDefault(l.getId(), List.of());
            Map<LaneSlot, OptionView> o = new EnumMap<>(LaneSlot.class);
            for (CoLoaderLaneOption x : terms.getOrDefault(l.getId(), List.of())) {
                List<TripRow> own = all.stream().filter(t -> t.coLoaderId().equals(x.getCoLoaderId()) && !t.departedAt().isBefore(from)).toList();
                o.put(x.getSlot(), option(x, names, admin, carded, score(own, terms(x), now, admin)));
            }
            int trial = (int) all.stream().filter(t -> t.arrivedAt() != null && !day(t.departedAt()).isBefore(l.getTrialFrom())).count();
            return new LaneView(l.getId(), new HubRef(l.getFromHubId(), hubs.get(l.getFromHubId())),
                    new HubRef(l.getToHubId(), hubs.get(l.getToHubId())), l.getLaneType(), l.getStatus(), l.getTrialFrom(), l.getLiveSince(),
                    trial, TRIAL_TRIPS, missing(l, o.get(LaneSlot.PRIMARY), o.get(LaneSlot.BACKUP), trial), o.get(LaneSlot.PRIMARY),
                    o.get(LaneSlot.BACKUP), l.getNotes());
        }).sorted(Comparator.comparing((LaneView v) -> String.valueOf(v.from().name())).thenComparing(v -> String.valueOf(v.to().name()))).toList();
    }

    private static List<String> missing(CoLoaderLane lane, OptionView primary, OptionView backup, int trial) {
        List<String> out = new ArrayList<>();
        if (primary == null) {
            out.add("Choose the primary co-loader");
        }
        if (backup == null) {
            out.add("Choose a backup co-loader");
        }
        Stream.of(primary, backup).filter(o -> o != null && !o.active())
                .forEach(o -> out.add(o.coLoaderName() + " is switched off in Masters"));
        if (lane.getStatus() != LaneStatus.LIVE && trial < TRIAL_TRIPS) {
            out.add(trial + " of " + TRIAL_TRIPS + " trial trips received");
        }
        return out;
    }

    private static OptionView option(CoLoaderLaneOption x, Map<UUID, CoLoader> names, boolean admin, Set<UUID> carded, Score score) {
        CoLoader c = names.get(x.getCoLoaderId());
        return new OptionView(x.getCoLoaderId(), name(names, x.getCoLoaderId()), c != null && c.isActive(), x.getRateBasis(),
                admin ? x.getRate() : null, x.getMinKg(), x.getTransitDays(), x.getDepartsAt(), days(x.getDepartureDays()),
                admin ? x.getLiability() : null, admin ? carded.contains(x.getCoLoaderId()) : null, score);
    }

    static Score score(List<TripRow> trips, Terms terms, Instant now, boolean admin) {
        List<Boolean> arrivals = trips.stream().map(t -> arrivedOnTime(t, terms, now)).filter(java.util.Objects::nonNull).toList();
        return new Score(trips.size(), (int) trips.stream().filter(t -> leftOnTime(t, terms)).count(), arrivals.size(),
                (int) arrivals.stream().filter(b -> b).count(), trips.stream().mapToInt(TripRow::parcels).sum(),
                trips.stream().mapToInt(t -> shortParcels(t, now)).sum(), trips.stream().mapToInt(TripRow::damaged).sum(),
                admin ? trips.stream().mapToInt(TripRow::claims).sum() : null,
                admin ? trips.stream().map(TripRow::claimAmount).reduce(BigDecimal.ZERO, BigDecimal::add) : null);
    }

    /** Against the agreed clock time nearest to the departure: 00:20 is 3 h 20 min late for a 21:00 vehicle, not 20 h early. */
    static boolean leftOnTime(TripRow t, Terms terms) {
        long late = ChronoUnit.MINUTES.between(LocalTime.parse(terms.departsAt()), t.departedAt().atZone(INDIA).toLocalTime());
        long day = Duration.ofDays(1).toMinutes();
        return Math.floorMod(late + day / 2, day) - day / 2 <= DEPARTURE_GRACE_MINUTES;
    }

    /** Null while the vehicle is on the way and not late yet. */
    static Boolean arrivedOnTime(TripRow t, Terms terms, Instant now) {
        LocalDate by = day(t.departedAt()).plusDays(terms.transitDays());
        if (t.arrivedAt() != null) {
            return !day(t.arrivedAt()).isAfter(by);
        }
        return day(now).isAfter(by) ? Boolean.FALSE : null;
    }

    /** Parcels not scanned in count only once the vehicle has been in for a day: until then they are still being scanned. */
    static int shortParcels(TripRow t, Instant now) {
        return t.arrivedAt() != null && now.isAfter(t.arrivedAt().plus(SCAN_IN_WITHIN)) ? t.shortAll() : t.marked();
    }

    private Map<LaneSlot, CoLoaderLaneOption> bySlot(UUID laneId, UUID companyId) {
        return options.findByCompanyIdAndLaneIdIn(companyId, List.of(laneId)).stream()
                .collect(Collectors.toMap(CoLoaderLaneOption::getSlot, Function.identity()));
    }

    private Map<UUID, CoLoader> coLoaderMap(UUID companyId) {
        return coLoaders.list(companyId, true).stream().collect(Collectors.toMap(CoLoader::getId, Function.identity()));
    }

    private static String name(Map<UUID, CoLoader> names, UUID id) {
        CoLoader c = names.get(id);
        return c == null ? "Co-loader" : c.getName();
    }

    private static Terms terms(CoLoaderLaneOption o) {
        return new Terms(o.getCoLoaderId(), o.getRateBasis(), o.getRate(), o.getMinKg(), o.getTransitDays(), o.getDepartsAt(),
                Set.copyOf(days(o.getDepartureDays())), o.getLiability());
    }

    private static List<DayOfWeek> days(String csv) {
        return csv == null ? List.of() : Arrays.stream(DayOfWeek.values()).filter(d -> csv.contains(d.name().substring(0, 3))).toList();
    }

    private static boolean admin() {
        return SecurityUtils.getCurrentUser().map(u -> u.hasRole(Roles.COMPANY_ADMIN)).orElse(false);
    }

    private static LocalDate since(int days) {
        return today().minusDays(Math.min(MAX_DAYS, Math.max(1, days)));
    }

    private static LocalDate today() {
        return LocalDate.now(INDIA);
    }

    private static LocalDate day(Instant at) {
        return at.atZone(INDIA).toLocalDate();
    }

    private static String clean(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
