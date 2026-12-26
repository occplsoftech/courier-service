package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.api.dto.AddBranchPincodesResponse;
import com.courier.modules.company.application.BranchPincodeMappingService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.customer.domain.HomeBranchLookupPort;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.ServiceCutoffs;
import com.courier.modules.partnerapplication.api.dto.FranchiseAreaDtos.SaveAreasRequest;
import com.courier.modules.partnerapplication.domain.FranchiseServiceArea;
import com.courier.modules.partnerapplication.domain.FranchiseServiceAreaRepository;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FranchiseAreaServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID MINE = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final LocalTime ELEVEN = LocalTime.of(11, 0);
    private static final LocalTime FIVE = LocalTime.of(17, 0);
    private static final LocalTime SIX = LocalTime.of(18, 0);

    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final FranchiseServiceAreaRepository areas = mock(FranchiseServiceAreaRepository.class);
    private final PincodeRepository pincodes = mock(PincodeRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final BranchPincodeMappingRepository mappings = mock(BranchPincodeMappingRepository.class);
    private final BranchPincodeMappingService mappingService = mock(BranchPincodeMappingService.class);
    private final HomeBranchLookupPort home = mock(HomeBranchLookupPort.class);
    private final FranchiseAreaService service = new FranchiseAreaService(applications, history, areas,
            new FranchisePlaces(pincodes, mappings, branches), branches, mappings, mappingService, home);

    private final PartnerApplication app = new PartnerApplication();
    private final Map<String, UUID> master = new HashMap<>();
    private final List<FranchiseServiceArea> rows = new ArrayList<>();
    private final List<BranchPincodeMapping> held = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        signIn(Roles.BRANCH_MANAGER);
        app.setCompanyId(COMPANY);
        app.setFranchiseType(FranchiseType.DELIVERY);
        app.setBranchId(MINE);
        IntStream.range(0, 40).forEach(i -> master.put(String.valueOf(411001 + i), UUID.randomUUID()));
        when(home.branchOfUser(COMPANY, USER)).thenReturn(Optional.of(MINE));
        when(applications.findByBranch(MINE, COMPANY)).thenReturn(Optional.of(app));
        Branch mine = branch(MINE, "Rao Logistics");
        when(mine.getAssignedHubId()).thenReturn(HUB);
        branch(HUB, "Pune Hub");
        branch(OTHER, "Baner Branch");
        when(areas.findByBranch(MINE, COMPANY)).thenAnswer(i -> rows.stream().filter(r -> !r.isDeleted()).toList());
        when(areas.save(any())).thenAnswer(i -> {
            if (!rows.contains(i.<FranchiseServiceArea>getArgument(0))) rows.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(mappings.findByCompanyIdAndBranchIdOrderByCreatedAtAsc(COMPANY, MINE)).thenAnswer(i -> held.stream()
                .filter(m -> m.getBranchId().equals(MINE)).toList());
        when(mappings.findByCompanyIdAndPincodeIdIn(eq(COMPANY), anyCollection())).thenAnswer(i -> held.stream()
                .filter(m -> ((Collection<?>) i.getArgument(1)).contains(m.getPincodeId())).toList());
        when(pincodes.findPlaces(any(), anyCollection())).thenAnswer(i -> ((Collection<?>) i.getArgument(1)).stream()
                .filter(master::containsKey).map(c -> place((String) c)).toList());
        when(pincodes.findCodes(any(), anyCollection())).thenAnswer(i -> master.entrySet().stream()
                .filter(e -> ((Collection<?>) i.getArgument(1)).contains(e.getValue())).map(e -> code(e.getKey())).toList());
        when(mappingService.addToOwnBranch(any(), any())).thenReturn(new AddBranchPincodesResponse(List.of(), List.of(), List.of()));
        area("411001", PartnerService.PARCEL);
        hold("411001", MINE);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "asha@rao.example", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private Branch branch(UUID id, String name) {
        Branch b = mock(Branch.class);
        when(b.getId()).thenReturn(id);
        when(b.getBranchName()).thenReturn(name);
        when(branches.findByIdWithinCompany(id, COMPANY)).thenReturn(Optional.of(b));
        return b;
    }

    private PincodeRepository.Place place(String pin) {
        PincodeRepository.Place p = mock(PincodeRepository.Place.class);
        when(p.getId()).thenReturn(master.get(pin));
        when(p.getCode()).thenReturn(pin);
        return p;
    }

    private PincodeRepository.Code code(String pin) {
        PincodeRepository.Code p = mock(PincodeRepository.Code.class);
        when(p.getId()).thenReturn(master.get(pin));
        when(p.getCode()).thenReturn(pin);
        return p;
    }

    private void area(String pin, PartnerService service) {
        FranchiseServiceArea a = new FranchiseServiceArea();
        a.setPincode(pin);
        a.setPincodeId(master.get(pin));
        a.setService(service);
        a.setFirstCutoffTime(ELEVEN);
        a.setSecondCutoffTime(FIVE);
        rows.add(a);
    }

    private BranchPincodeMapping hold(String pin, UUID branchId) {
        BranchPincodeMapping m = new BranchPincodeMapping();
        m.setPincodeId(master.get(pin));
        m.setBranchId(branchId);
        held.add(m);
        return m;
    }

    private static PincodeServices row(String pin, LocalTime second, PartnerService... services) {
        return new PincodeServices(pin, java.util.Arrays.stream(services).map(s -> new ServiceCutoffs(s, ELEVEN, second)).toList());
    }

    private static SaveAreasRequest add(String... pins) {
        return new SaveAreasRequest(java.util.Arrays.stream(pins).map(p -> row(p, FIVE, PartnerService.PARCEL)).toList(), null, null);
    }

    private static SaveAreasRequest change(PincodeServices row) {
        return new SaveAreasRequest(null, List.of(row), null);
    }

    private String note() {
        ArgumentCaptor<PartnerApplicationHistory> h = ArgumentCaptor.forClass(PartnerApplicationHistory.class);
        verify(history).save(h.capture());
        assertThat(h.getValue().getAction()).isEqualTo(PartnerApplicationHistoryAction.AREAS_CHANGED);
        assertThat(h.getValue().getChangedByUserId()).isEqualTo(USER);
        return h.getValue().getNote();
    }

    @Test
    @DisplayName("the franchise sees its own PIN codes, also one the office mapped that has no services yet")
    void view() {
        hold("411014", MINE);
        var seen = service.get(null);
        assertThat(seen.office()).isFalse();
        assertThat(seen.hubId()).isNull();
        assertThat(seen.pincodes()).extracting(p -> p.pincode() + ":" + p.services().size()).containsExactly("411001:1", "411014:0");
    }

    @Test
    @DisplayName("another branch, or a branch that is no franchise, is refused")
    void otherBranches() {
        assertThatThrownBy(() -> service.get(OTHER)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.save(OTHER, add("411002"))).isInstanceOf(ResourceNotFoundException.class);
        when(home.branchOfUser(COMPANY, USER)).thenReturn(Optional.of(OTHER));
        assertThatThrownBy(() -> service.get(null)).isInstanceOf(BusinessRuleException.class);
        assertThat(service.runsFranchise()).isFalse();
    }

    @Test
    @DisplayName("the menu is for the manager of a franchise branch only")
    void menu() {
        assertThat(service.runsFranchise()).isTrue();
        signIn("BOOKING_OPERATOR");
        assertThat(service.runsFranchise()).isFalse();
        signIn(Roles.COMPANY_ADMIN);
        assertThat(service.runsFranchise()).isFalse();
    }

    @Test
    @DisplayName("a delivery franchise adds a free PIN code: mapped, saved and noted")
    void addFree() {
        var seen = service.save(null, add("411002"));
        verify(applications).findForUpdate(any(), eq(COMPANY));
        verify(mappingService).addToOwnBranch(MINE, List.of(master.get("411002")));
        assertThat(seen.pincodes()).extracting(p -> p.pincode()).containsExactly("411001", "411002");
        assertThat(rows.get(1).getBranchId()).isEqualTo(MINE);
        assertThat(rows.get(1).getPincodeId()).isEqualTo(master.get("411002"));
        assertThat(note()).isEqualTo("Added PIN codes: 411002.");
    }

    @Test
    @DisplayName("a PIN code another branch delivers stops the whole save, its own hub's too")
    void addHeld() {
        hold("411002", OTHER);
        hold("411003", HUB);
        assertThatThrownBy(() -> service.save(null, add("411004", "411002", "411003"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("411002 (Baner Branch)").hasMessageContaining("411003 (Pune Hub)").hasMessageContaining("Ask the office");
        verify(mappingService, never()).addToOwnBranch(any(), any());
        verify(areas, never()).save(any());
    }

    @Test
    @DisplayName("the office may move a PIN code over from the franchise's own hub")
    void officeMovesFromHub() {
        signIn(Roles.COMPANY_ADMIN);
        BranchPincodeMapping atHub = hold("411003", HUB);
        assertThat(service.get(MINE).hubId()).isEqualTo(HUB);
        service.save(MINE, add("411003"));
        verify(mappingService).removePincode(HUB, atHub.getId());
        verify(mappingService).addToOwnBranch(MINE, List.of(master.get("411003")));
    }

    @Test
    @DisplayName("a booking franchise is never mapped; a super franchise leaves held PIN codes where they are")
    void otherTypes() {
        hold("411002", OTHER);
        app.setFranchiseType(FranchiseType.BOOKING);
        service.save(null, add("411002", "411004"));
        verify(mappingService, never()).addToOwnBranch(any(), any());
        app.setFranchiseType(FranchiseType.SUPER);
        rows.removeIf(r -> !r.getPincode().equals("411001"));
        service.save(null, add("411002", "411004"));
        verify(mappingService).addToOwnBranch(MINE, List.of(master.get("411004")));
    }

    @Test
    @DisplayName("changing a PIN code sets exactly the services sent, and a held one stays put")
    void changeServices() {
        area("411001", PartnerService.DOCUMENT);
        service.save(null, change(row("411001", SIX, PartnerService.PARCEL, PartnerService.REVERSE_PICKUP)));
        assertThat(rows.stream().filter(r -> !r.isDeleted())).extracting(r -> r.getService() + " " + r.getSecondCutoffTime())
                .containsExactlyInAnyOrder("PARCEL 18:00", "REVERSE_PICKUP 18:00");
        verify(mappingService, never()).addToOwnBranch(any(), any());
        assertThat(note()).isEqualTo("Changed services or cut-offs at: 411001.");
    }

    @Test
    @DisplayName("a PIN code sent as it already is writes nothing")
    void unchanged() {
        service.save(null, change(row("411001", FIVE, PartnerService.PARCEL)));
        verify(areas, never()).save(any());
        verify(history, never()).save(any());
    }

    @Test
    @DisplayName("a page opened before someone else's save cannot undo it")
    void stale() {
        assertThatThrownBy(() -> service.save(null, change(row("411009", FIVE, PartnerService.PARCEL))))
                .hasMessageContaining("No longer in the list: 411009");
        assertThatThrownBy(() -> service.save(null, add("411001"))).hasMessageContaining("Already in the list: 411001");
    }

    @Test
    @DisplayName("only the office removes a PIN code; it also leaves the branch")
    void remove() {
        SaveAreasRequest remove = new SaveAreasRequest(null, null, List.of("411001"));
        assertThatThrownBy(() -> service.save(null, remove)).isInstanceOf(ForbiddenException.class);
        signIn(Roles.COMPANY_ADMIN);
        service.save(MINE, remove);
        assertThat(rows).allMatch(FranchiseServiceArea::isDeleted);
        verify(mappingService).removePincode(MINE, held.get(0).getId());
        assertThat(note()).isEqualTo("Removed PIN codes: 411001.");
    }

    @Test
    @DisplayName("cut-offs and services are checked, and a long list still fits the note")
    void rules() {
        assertThatThrownBy(() -> service.save(null, change(row("411001", LocalTime.of(10, 0), PartnerService.PARCEL))))
                .hasMessageContaining("second cut-off must be later");
        assertThatThrownBy(() -> service.save(null, add("999999"))).hasMessageContaining("Not in the PIN code master: 999999");
        assertThatThrownBy(() -> service.save(null, add("411002", "411002"))).hasMessageContaining("listed twice");
        service.save(null, add(IntStream.range(1, 40).mapToObj(i -> String.valueOf(411001 + i)).toArray(String[]::new)));
        assertThat(note()).endsWith("and 19 more.").hasSizeLessThan(1000);
    }
}
