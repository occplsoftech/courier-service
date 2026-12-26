package com.courier.modules.coloaderlane.application;

import com.courier.modules.coloaderlane.application.CoLoaderLaneService.LaneView;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.Route;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.SaveLane;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.Score;
import com.courier.modules.coloaderlane.application.CoLoaderLaneService.Terms;
import com.courier.modules.coloaderlane.application.LaneTripQueries.TripRow;
import com.courier.modules.coloaderlane.domain.CoLoaderLane;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneOption;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneOptionRepository;
import com.courier.modules.coloaderlane.domain.CoLoaderLaneRepository;
import com.courier.modules.coloaderlane.domain.LaneRateBasis;
import com.courier.modules.coloaderlane.domain.LaneStatus;
import com.courier.modules.coloaderlane.domain.LaneType;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CoLoaderLaneServiceTest {

    private final UUID company = UUID.randomUUID();
    private final CoLoaderLaneRepository lanes = mock(CoLoaderLaneRepository.class);
    private final CoLoaderLaneOptionRepository options = mock(CoLoaderLaneOptionRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CoLoaderRepository coLoaders = mock(CoLoaderRepository.class);
    private final LaneTripQueries queries = mock(LaneTripQueries.class);
    private final CoLoaderLaneService service = new CoLoaderLaneService(lanes, options, branches, coLoaders, queries);

    private final Map<UUID, CoLoaderLane> laneRows = new LinkedHashMap<>();
    private final List<CoLoaderLaneOption> optionRows = new ArrayList<>();
    private final Map<UUID, Branch> branchRows = new LinkedHashMap<>();
    private final List<CoLoader> coLoaderRows = new ArrayList<>();
    private final List<TripRow> tripRows = new ArrayList<>();

    private final Branch pune = branch("Pune Hub", BranchType.HUB);
    private final Branch nagpur = branch("Nagpur Hub", BranchType.HUB);
    private final UUID nightBird = coLoader("NIGHT BIRD");
    private final UUID sharma = coLoader("SHARMA");
    private final UUID other = coLoader("OTHER");

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        signIn(Roles.COMPANY_ADMIN);
        when(lanes.saveAndFlush(any())).thenAnswer(i -> {
            CoLoaderLane l = i.getArgument(0);
            if (l.getId() == null) {
                l.setId(UUID.randomUUID());
            }
            laneRows.put(l.getId(), l);
            return l;
        });
        when(lanes.findWithinCompany(any(), any())).thenAnswer(i -> Optional.ofNullable(laneRows.get(i.<UUID>getArgument(0))));
        when(lanes.findByCompanyId(company)).thenAnswer(i -> List.copyOf(laneRows.values()));
        when(lanes.findByCompanyIdAndToHubId(any(), any())).thenAnswer(i -> laneRows.values().stream()
                .filter(l -> l.getToHubId().equals(i.getArgument(1))).toList());
        when(options.save(any())).thenAnswer(i -> {
            CoLoaderLaneOption o = i.getArgument(0);
            optionRows.remove(o);
            if (!o.isDeleted()) {
                optionRows.add(o);
            }
            return o;
        });
        when(options.findByCompanyIdAndLaneIdIn(any(), any())).thenAnswer(i -> optionRows.stream()
                .filter(o -> i.<java.util.Collection<UUID>>getArgument(1).contains(o.getLaneId())).toList());
        when(branches.findByIdWithinCompany(any(), any())).thenAnswer(i -> Optional.ofNullable(branchRows.get(i.<UUID>getArgument(0))));
        when(branches.findAllById(any())).thenAnswer(i -> List.copyOf(branchRows.values()));
        when(coLoaders.findWithinCompany(any(), any())).thenAnswer(i -> coLoaderRows.stream()
                .filter(c -> c.getId().equals(i.getArgument(0))).findFirst());
        when(coLoaders.list(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(coLoaderRows);
        when(queries.trips(any(), any(), any())).thenReturn(tripRows);
        when(queries.withRateCard(any(), any())).thenReturn(Set.of(nightBird));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role) {
        AuthenticatedUser u = new AuthenticatedUser(UUID.randomUUID(), company, "u@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    private Branch branch(String name, BranchType type) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setBranchName(name);
        b.setBranchType(type);
        b.setStatus(BranchStatus.ACTIVE);
        branchRows.put(b.getId(), b);
        return b;
    }

    private UUID coLoader(String name) {
        CoLoader c = new CoLoader();
        c.setId(UUID.randomUUID());
        c.setName(name);
        coLoaderRows.add(c);
        return c.getId();
    }

    private static Terms terms(UUID coLoader) {
        return new Terms(coLoader, LaneRateBasis.PER_KG, new BigDecimal("6.50"), null, 1, "21:00", Set.of(), "Full value");
    }

    private SaveLane lane(Terms primary, Terms backup) {
        return new SaveLane(pune.getId(), nagpur.getId(), LaneType.METRO, null, null, primary, backup);
    }

    private static Instant at(String india) {
        return Instant.parse(india + ":00+05:30");
    }

    private static TripRow trip(UUID lane, UUID coLoader, Instant left, Instant in) {
        return new TripRow(lane, UUID.randomUUID(), "M", coLoader, left, in, 10, 1, 3, 1, 1, new BigDecimal("500"));
    }

    private void received(UUID lane, UUID coLoader, int n) {
        for (int i = 0; i < n; i++) {
            tripRows.add(trip(lane, coLoader, Instant.now(), Instant.now()));
        }
    }

    @Test
    void aNewLaneIsOnTrialAndSaysWhatIsMissing() {
        LaneView v = service.create(lane(terms(nightBird), null));

        assertThat(v.status()).isEqualTo(LaneStatus.TRIAL);
        assertThat(v.missing()).containsExactly("Choose a backup co-loader", "0 of 5 trial trips received");
        assertThat(v.primary().rateCard()).isTrue();
        assertThatThrownBy(() -> service.goLive(v.id())).hasMessageContaining("Choose a backup co-loader; 0 of 5 trial trips received");
    }

    @Test
    void refusesTheSameHubABranchThatIsNoHubAndADuplicate() {
        Branch shop = branch("Baner", BranchType.BRANCH);
        assertThatThrownBy(() -> service.create(new SaveLane(pune.getId(), pune.getId(), LaneType.METRO, null, null, null, null)))
                .hasMessageContaining("two different hubs");
        assertThatThrownBy(() -> service.create(new SaveLane(pune.getId(), shop.getId(), LaneType.METRO, null, null, null, null)))
                .hasMessageContaining("Baner is not an active hub");
        when(lanes.existsByCompanyIdAndFromHubIdAndToHubId(company, pune.getId(), nagpur.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.create(lane(null, null))).hasMessageContaining("already a lane from Pune Hub to Nagpur Hub");
    }

    @Test
    void theBackupIsAnotherCoLoaderAndNeedsAPrimary() {
        assertThatThrownBy(() -> service.create(lane(terms(nightBird), terms(nightBird)))).hasMessageContaining("different co-loader");
        assertThatThrownBy(() -> service.create(lane(null, terms(nightBird)))).hasMessageContaining("primary co-loader before");
    }

    @Test
    void fiveReceivedTripsWithEitherCoLoaderMakeItReady() {
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        received(id, nightBird, 3);
        received(id, sharma, 1);
        tripRows.add(trip(id, nightBird, Instant.now(), null));
        assertThatThrownBy(() -> service.goLive(id)).hasMessageContaining("4 of 5 trial trips received");

        received(id, sharma, 1);
        LaneView v = service.goLive(id);

        assertThat(v.status()).isEqualTo(LaneStatus.LIVE);
        assertThat(v.liveSince()).isNotNull();
        assertThat(service.pause(id).status()).isEqualTo(LaneStatus.PAUSED);
    }

    @Test
    void tripsBeforeTheTrialStartedDoNotCount() {
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        tripRows.add(trip(id, nightBird, Instant.now().minus(3, ChronoUnit.DAYS), Instant.now().minus(2, ChronoUnit.DAYS)));
        assertThat(service.list(90).get(0).trialTrips()).isZero();

        LaneView v = service.update(id, new SaveLane(null, null, LaneType.METRO, LocalDate.now(CoLoaderLaneService.INDIA).minusDays(10), null,
                terms(nightBird), terms(sharma)));
        assertThat(v.trialTrips()).isEqualTo(1);
    }

    @Test
    void swappingPrimaryAndBackupKeepsALaneLiveANewPrimarySendsItBackToTrial() {
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        received(id, nightBird, 5);
        service.goLive(id);

        assertThat(service.update(id, lane(terms(sharma), terms(nightBird))).status()).isEqualTo(LaneStatus.LIVE);
        LaneView v = service.update(id, lane(terms(other), terms(nightBird)));
        assertThat(v.status()).isEqualTo(LaneStatus.TRIAL);
        assertThat(v.liveSince()).isNull();
        assertThat(v.trialFrom()).isEqualTo(LocalDate.now(CoLoaderLaneService.INDIA));
    }

    @Test
    void aSwitchedOffCoLoaderCannotJoinButMayStay() {
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        coLoaderRows.stream().filter(c -> !c.getId().equals(sharma)).forEach(c -> c.setActive(false));

        assertThat(service.update(id, lane(terms(nightBird), terms(sharma))).missing()).contains("NIGHT BIRD is switched off in Masters");
        assertThatThrownBy(() -> service.update(id, lane(terms(other), terms(sharma)))).hasMessageContaining("OTHER is switched off");
    }

    @Test
    void onlyTheAdminSeesRatesAndClaims() {
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        received(id, nightBird, 1);
        assertThat(service.list(90).get(0).primary().rate()).isEqualByComparingTo("6.50");
        assertThat(service.trips(id, 90).get(0).claims()).isEqualTo(1);

        signIn(Roles.HUB_MANAGER);
        LaneView v = service.list(90).get(0);
        assertThat(v.primary().rate()).isNull();
        assertThat(v.primary().liability()).isNull();
        assertThat(v.primary().rateCard()).isNull();
        assertThat(v.primary().score().claims()).isNull();
        assertThat(v.primary().departsAt()).isEqualTo("21:00");
        assertThat(service.trips(id, 90).get(0).claimAmount()).isNull();
    }

    @Test
    void departureDaysAreKeptInOrderAndAllSevenMeansEveryDay() {
        Terms some = new Terms(nightBird, LaneRateBasis.PER_TRIP, BigDecimal.TEN, null, 2, "18:30",
                Set.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), null);
        UUID id = service.create(lane(some, null)).id();
        assertThat(service.list(90).get(0).primary().departureDays()).containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

        service.update(id, lane(new Terms(nightBird, LaneRateBasis.PER_TRIP, BigDecimal.TEN, null, 2, "18:30",
                Set.of(DayOfWeek.values()), null), null));
        assertThat(service.list(90).get(0).primary().departureDays()).isEmpty();
    }

    @Test
    void departureIsComparedWithTheNearestAgreedTimeAcrossMidnight() {
        Terms nine = terms(nightBird);
        assertThat(CoLoaderLaneService.leftOnTime(trip(null, nightBird, at("2026-12-01T21:30"), null), nine)).isTrue();
        assertThat(CoLoaderLaneService.leftOnTime(trip(null, nightBird, at("2026-12-01T21:31"), null), nine)).isFalse();
        assertThat(CoLoaderLaneService.leftOnTime(trip(null, nightBird, at("2026-12-02T00:20"), null), nine)).isFalse();
        assertThat(CoLoaderLaneService.leftOnTime(trip(null, nightBird, at("2026-12-01T18:00"), null), nine)).isTrue();
        Terms midnight = new Terms(nightBird, LaneRateBasis.PER_KG, BigDecimal.ONE, null, 1, "00:10", Set.of(), null);
        assertThat(CoLoaderLaneService.leftOnTime(trip(null, nightBird, at("2026-12-01T23:50"), null), midnight)).isTrue();
    }

    @Test
    void theScorecardCountsLateOpenAndShort() {
        Instant now = at("2026-12-10T12:00");
        Score s = CoLoaderLaneService.score(List.of(
                trip(null, nightBird, at("2026-12-01T21:00"), at("2026-12-02T23:00")),   // next day: on time
                trip(null, nightBird, at("2026-12-02T23:00"), at("2026-12-04T01:00")),   // left late, came late
                trip(null, nightBird, at("2026-12-05T21:00"), null),                     // never came: late
                trip(null, nightBird, at("2026-12-09T21:00"), null),                     // due today: not judged yet
                trip(null, nightBird, at("2026-12-09T21:00"), at("2026-12-10T08:00"))),  // still being scanned in
                terms(nightBird), now, true);

        assertThat(s.trips()).isEqualTo(5);
        assertThat(s.leftOnTime()).isEqualTo(4);
        assertThat(s.due()).isEqualTo(4);
        assertThat(s.arrivedOnTime()).isEqualTo(2);
        assertThat(s.shortParcels()).isEqualTo(3 + 3 + 1 + 1 + 1);
        assertThat(s.damaged()).isEqualTo(5);
        assertThat(s.claimAmount()).isEqualByComparingTo("2500");
    }

    @Test
    void theRouteOfABranchIsReadyWithALiveLaneIntoItsHub() {
        Branch shop = branch("Wardha", BranchType.BRANCH);
        assertThat(service.route(shop.getId())).isEqualTo(new Route(null, false, List.of()));

        shop.assignHub(nagpur.getId());
        UUID id = service.create(lane(terms(nightBird), terms(sharma))).id();
        assertThat(service.route(shop.getId()).ready()).isFalse();
        received(id, nightBird, 5);
        service.goLive(id);

        Route r = service.route(shop.getId());
        assertThat(r.ready()).isTrue();
        assertThat(r.hub()).isEqualTo("Nagpur Hub");
        assertThat(r.lanes()).singleElement().satisfies(l -> {
            assertThat(l.fromHub()).isEqualTo("Pune Hub");
            assertThat(l.coLoader()).isEqualTo("NIGHT BIRD");
        });
        assertThat(service.route(nagpur.getId()).ready()).isTrue();
    }
}
