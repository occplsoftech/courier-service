package com.courier.modules.pincodedemand.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.pincodedemand.application.PincodeDemandQueries.Asked;
import com.courier.modules.pincodedemand.application.PincodeDemandQueries.Hits;
import com.courier.modules.pincodedemand.application.PincodeDemandService.DemandRow;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Now;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Report;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Show;
import com.courier.modules.pincodedemand.domain.PincodePlan;
import com.courier.modules.pincodedemand.domain.PincodePlanRepository;
import com.courier.modules.pincodedemand.domain.PincodePlanStatus;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PincodeDemandServiceTest {

    private static final YearMonth DEC = YearMonth.of(2026, 12);
    private static final LocalDate DAY = DEC.atDay(5);

    private final UUID company = UUID.randomUUID();
    private final UUID baner = UUID.randomUUID();
    private final UUID pune = UUID.randomUUID();
    private final UUID pincodeId = UUID.randomUUID();
    private final PincodeDemandQueries queries = mock(PincodeDemandQueries.class);
    private final PincodePlanRepository plans = mock(PincodePlanRepository.class);
    private final PincodeRepository pincodes = mock(PincodeRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final BranchPincodeMappingRepository mappings = mock(BranchPincodeMappingRepository.class);
    private final PincodePlanNotifier notifier = mock(PincodePlanNotifier.class);
    private final PincodeDemandService service = new PincodeDemandService(queries, plans, pincodes, branches, mappings, notifier);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        branch(baner, "Baner");
        branch(pune, "Pune Hub");
        place("411045", false);
        when(mappings.findByCompanyIdAndPincodeId(any(), any())).thenReturn(Optional.empty());
        when(plans.findByCompanyIdAndPincode(any(), any())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private void branch(UUID id, String name) {
        Branch b = new Branch();
        b.setId(id);
        b.setBranchName(name);
        b.setStatus(BranchStatus.ACTIVE);
        when(branches.findByIdWithinCompany(id, company)).thenReturn(Optional.of(b));
    }

    private void place(String code, boolean on) {
        PincodeRepository.Place p = mock(PincodeRepository.Place.class);
        when(p.getId()).thenReturn(pincodeId);
        when(p.getCode()).thenReturn(code);
        when(p.getDistrict()).thenReturn("Pune");
        when(p.isServiceable()).thenReturn(on);
        when(pincodes.findPlaces(any(), anyCollection())).thenReturn(List.of(p));
    }

    private static Asked asked(String pin, boolean pincodeOn, String name, boolean on) {
        return new Asked(pin, true, pincodeOn, name, on);
    }

    private PincodePlan planned(UUID branch) {
        PincodePlan p = new PincodePlan();
        p.setCompanyId(company);
        p.setPincode("411045");
        p.setStatus(PincodePlanStatus.PLANNED);
        p.setBranchId(branch);
        when(plans.findByCompanyIdAndPincode(company, "411045")).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    void whatIsStillOffDecidesTheStatus() {
        assertThat(PincodeDemandService.now(List.of(new Asked("9", false, false, null, false)))).isEqualTo(Now.NOT_ON_FILE);
        assertThat(PincodeDemandService.now(List.of(asked("9", false, "Air", true)))).isEqualTo(Now.OFF);
        assertThat(PincodeDemandService.now(List.of(asked("9", true, null, true), asked("9", true, "Air", false)))).isEqualTo(Now.PART_OFF);
        assertThat(PincodeDemandService.now(List.of(asked("9", true, null, true), asked("9", true, "Camp", true)))).isEqualTo(Now.SERVED);
    }

    @Test
    void ranksTheMonthComparesTheOneBeforeAndFiltersWithoutChangingRanks() {
        when(queries.hits(company, DEC.atDay(1), DEC.atEndOfMonth())).thenReturn(List.of(
                new Hits("411045", 9, 4, 5, 2, 2, 0, DAY), new Hits("411046", 3, 1, 3, 0, 0, 0, DAY)));
        when(queries.hits(company, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of(new Hits("411046", 7, 1, 7, 0, 0, 0, LocalDate.of(2026, 11, 3))));
        when(queries.asked(eq(company), any(), any())).thenReturn(List.of(
                asked("411045", false, null, false), asked("411046", true, null, true)));
        when(queries.nearby(eq(company), anyList())).thenReturn(Map.of());

        Report all = service.build(DEC, null, null, 0, 25);
        assertThat(all.requests()).isEqualTo(12);
        assertThat(all.counts()).containsOnly(Map.entry(Show.OPEN, 1L), Map.entry(Show.SERVED, 1L));

        List<DemandRow> served = service.build(DEC, Show.SERVED, null, 0, 25).rows().getContent();
        assertThat(served).singleElement().satisfies(r -> {
            assertThat(r.rank()).isEqualTo(2);
            assertThat(r.lastMonth()).isEqualTo(7);
        });
        assertThat(service.build(DEC, null, "pune", 0, 25).rows().getContent()).extracting(DemandRow::pincode).containsExactly("411045");
        verify(queries).nearby(company, List.of()); // only for PIN codes still off
    }

    @Test
    void plansTheFirstOfNextMonthAndTellsTheBranchOnce() {
        PincodeDemandService.Plan plan = service.switchOn("411045", baner);
        assertThat(plan.status()).isEqualTo(PincodePlanStatus.PLANNED);
        assertThat(plan.branchName()).isEqualTo("Baner");
        assertThat(plan.startsOn()).isEqualTo(YearMonth.now(PincodeDemandService.INDIA).plusMonths(1).atDay(1));
        verify(notifier).planned(company, baner, "411045", plan.startsOn());

        planned(pune);
        service.switchOn("411045", pune);
        verify(notifier, never()).planned(any(), eq(pune), any(), any());
    }

    @Test
    void anotherBranchChosenTellsBoth() {
        planned(pune);
        service.switchOn("411045", baner);
        verify(notifier).cancelled(company, pune, "411045");
        verify(notifier).planned(eq(company), eq(baner), eq("411045"), any());
    }

    @Test
    void refusesWhatCannotBeSwitchedOn() {
        BranchPincodeMapping m = new BranchPincodeMapping();
        m.setBranchId(pune);
        when(mappings.findByCompanyIdAndPincodeId(company, pincodeId)).thenReturn(Optional.of(m));
        assertThatThrownBy(() -> service.switchOn("411045", baner)).hasMessageContaining("already with Pune Hub");

        branches.findByIdWithinCompany(baner, company).orElseThrow().setAllowDelivery(false);
        assertThatThrownBy(() -> service.switchOn("411045", baner)).hasMessageContaining("Baner does not deliver");

        place("411045", true);
        assertThatThrownBy(() -> service.switchOn("411045", baner)).hasMessageContaining("already switched on");
        when(pincodes.findPlaces(any(), anyCollection())).thenReturn(List.of());
        assertThatThrownBy(() -> service.switchOn("411045", baner)).hasMessageContaining("not in Masters");
        verify(plans, never()).save(any());
    }

    @Test
    void watchingOrUndoingAPlanTellsTheBranch() {
        PincodePlan p = planned(pune);
        service.watch("411045");
        assertThat(p.getStatus()).isEqualTo(PincodePlanStatus.WATCH);
        assertThat(p.getBranchId()).isNull();
        verify(notifier).cancelled(company, pune, "411045");

        service.clear("411045");
        assertThat(p.isDeleted()).isTrue();
    }
}
