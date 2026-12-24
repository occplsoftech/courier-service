package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.api.dto.AddBranchPincodesResponse;
import com.courier.modules.company.application.BranchPincodeMappingService;
import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.command.CreateBranchCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.CreateFranchiseBranchRequest;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.PincodeServices;
import com.courier.modules.partnerapplication.api.dto.BranchSetupDtos.ServiceCutoffs;
import com.courier.modules.partnerapplication.domain.FranchiseServiceArea;
import com.courier.modules.partnerapplication.domain.FranchiseServiceAreaRepository;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.LocationTier;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FranchiseBranchServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final UUID NEW_BRANCH = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final LocalTime ELEVEN = LocalTime.of(11, 0);
    private static final LocalTime FIVE = LocalTime.of(17, 0);

    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationPincodeRepository requested = mock(PartnerApplicationPincodeRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final FranchiseServiceAreaRepository areas = mock(FranchiseServiceAreaRepository.class);
    private final PincodeRepository pincodes = mock(PincodeRepository.class);
    private final BranchService branchService = mock(BranchService.class);
    private final BranchPincodeMappingService mappingService = mock(BranchPincodeMappingService.class);
    private final BranchPincodeMappingRepository mappings = mock(BranchPincodeMappingRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CompanyUserRepository users = mock(CompanyUserRepository.class);
    private final FranchiseBranchService service = new FranchiseBranchService(applications, requested, history, areas,
            new FranchisePlaces(pincodes, mappings, branches), branchService, mappingService, mappings, users);

    private final PartnerApplication app = new PartnerApplication();
    private final Map<String, UUID> master = new HashMap<>();
    private final List<BranchPincodeMapping> held = new ArrayList<>();
    private final User login = new User();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        app.setCompanyId(COMPANY);
        app.setReferenceNo("FR-000007");
        app.setStatus(PartnerApplicationStatus.APPROVED);
        app.setFranchiseType(FranchiseType.DELIVERY);
        app.setLocationTier(LocationTier.TIER_2);
        app.setOwnerName("Asha Vijay Rao");
        app.setFirmName("Rao Logistics");
        app.setMobile("9876543210");
        app.setEmail("Asha@rao.example");
        app.setOfficeAddress("x".repeat(300));
        app.setOfficePincode("411001");
        List.of("411001", "411014", "411045").forEach(p -> master.put(p, UUID.randomUUID()));
        when(applications.findByIdWithinCompany(ID, COMPANY)).thenReturn(Optional.of(app));
        when(pincodes.findPlaces(any(), anyCollection())).thenAnswer(i -> ((Collection<?>) i.getArgument(1)).stream()
                .filter(master::containsKey).map(c -> place((String) c)).toList());
        when(mappings.findByCompanyIdAndPincodeIdIn(eq(COMPANY), anyCollection())).thenAnswer(i -> held.stream()
                .filter(m -> ((Collection<?>) i.getArgument(1)).contains(m.getPincodeId())).toList());
        when(mappingService.addPincodes(any(), any())).thenReturn(new AddBranchPincodesResponse(List.of(), List.of(), List.of()));
        UUID userId = UUID.randomUUID();
        when(users.findByIdWithinCompany(userId, COMPANY)).thenReturn(Optional.of(login));
        Branch branch = branch(NEW_BRANCH, "Rao Logistics");
        when(branchService.create(any())).thenReturn(new BranchService.BranchCreation(branch, userId, "asha@rao.example",
                "generated", true, UUID.randomUUID(), "BRANCH_MANAGER"));
        Branch hub = branch(HUB, "Pune Hub");
        Branch other = branch(OTHER_BRANCH, "Baner Branch");
        when(branches.findByIdWithinCompany(HUB, COMPANY)).thenReturn(Optional.of(hub));
        when(branches.findByIdWithinCompany(OTHER_BRANCH, COMPANY)).thenReturn(Optional.of(other));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static Branch branch(UUID id, String name) {
        Branch b = mock(Branch.class);
        when(b.getId()).thenReturn(id);
        when(b.getBranchName()).thenReturn(name);
        when(b.getBranchCode()).thenReturn("RAO01");
        return b;
    }

    private PincodeRepository.Place place(String code) {
        PincodeRepository.Place p = mock(PincodeRepository.Place.class);
        when(p.getId()).thenReturn(master.get(code));
        when(p.getCode()).thenReturn(code);
        return p;
    }

    private BranchPincodeMapping hold(String pin, UUID branchId) {
        BranchPincodeMapping m = new BranchPincodeMapping();
        m.setPincodeId(master.get(pin));
        m.setBranchId(branchId);
        held.add(m);
        return m;
    }

    private static PincodeServices row(String pin, ServiceCutoffs... services) {
        return new PincodeServices(pin, Arrays.asList(services));
    }

    private static PincodeServices row(String pin) {
        return row(pin, new ServiceCutoffs(PartnerService.PARCEL, ELEVEN, FIVE));
    }

    private static CreateFranchiseBranchRequest request(UUID hub, PincodeServices... rows) {
        return new CreateFranchiseBranchRequest("RAO01", "Rao Logistics", "asha@rao.example", null, hub, List.of(rows));
    }

    @Test
    @DisplayName("a delivery franchise: a PDP with the applicant's details, its login, pincodes, services and cut-offs")
    void delivery() {
        var done = service.create(ID, request(HUB, row("411001", new ServiceCutoffs(PartnerService.DOCUMENT, ELEVEN, FIVE),
                new ServiceCutoffs(PartnerService.PARCEL, ELEVEN, FIVE)), row("411014")));

        ArgumentCaptor<CreateBranchCommand> c = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(c.capture());
        assertThat(c.getValue().branchType()).isEqualTo(BranchType.PICKUP_DELIVERY_PARTNER);
        assertThat(c.getValue().allowBooking()).isFalse();
        assertThat(c.getValue().allowDelivery()).isTrue();
        assertThat(c.getValue().addressLine1()).hasSize(255);
        assertThat(c.getValue().addressLine2()).hasSize(45);
        assertThat(c.getValue().branchUser().firstName()).isEqualTo("Asha");
        assertThat(c.getValue().branchUser().lastName()).isEqualTo("Vijay Rao");
        assertThat(c.getValue().branchUser().password()).isNull();
        assertThat(c.getValue().remarks()).contains("FR-000007", "Owned by Other", "Tier 2");
        verify(branchService).assignHub(NEW_BRANCH, HUB);
        verify(mappingService).addPincodes(NEW_BRANCH, List.of(master.get("411001"), master.get("411014")));
        ArgumentCaptor<FranchiseServiceArea> saved = ArgumentCaptor.forClass(FranchiseServiceArea.class);
        verify(areas, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).allMatch(s -> s.getBranchId().equals(NEW_BRANCH) && s.getFirstCutoffTime().equals(ELEVEN)
                && s.getSecondCutoffTime().equals(FIVE));
        assertThat(app.getBranchId()).isEqualTo(NEW_BRANCH);
        assertThat(login.isMustChangePassword()).isTrue();
        assertThat(done.temporaryPassword()).isEqualTo("generated");
        assertThat(done.deliveryPincodes()).containsExactly("411001", "411014");
    }

    @Test
    @DisplayName("delivery: a pincode of another branch stops everything; one of its own hub moves over")
    void deliveryHeld() {
        BranchPincodeMapping atHub = hold("411001", HUB);
        hold("411045", OTHER_BRANCH);
        assertThatThrownBy(() -> service.create(ID, request(HUB, row("411001"), row("411045"))))
                .hasMessageContaining("411045 (Baner Branch)").hasMessageNotContaining("411001");
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001")))).hasMessageContaining("411001 (Pune Hub)");
        verify(branchService, never()).create(any());

        var done = service.create(ID, request(HUB, row("411001"), row("411014")));
        verify(mappingService).removePincode(HUB, atHub.getId());
        assertThat(done.movedFromHub()).containsExactly("411001");
        assertThat(done.deliveryPincodes()).containsExactly("411001", "411014");
    }

    @Test
    @DisplayName("a super franchise is a hub: it takes the free pincodes, the rest stay with their branch")
    void superFranchise() {
        app.setFranchiseType(FranchiseType.SUPER);
        hold("411045", OTHER_BRANCH);
        assertThatThrownBy(() -> service.create(ID, request(HUB, row("411001")))).hasMessageContaining("hub itself");
        var done = service.create(ID, request(null, row("411001"), row("411045")));
        ArgumentCaptor<CreateBranchCommand> c = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(c.capture());
        assertThat(c.getValue().branchType()).isEqualTo(BranchType.HUB);
        verify(mappingService).addPincodes(NEW_BRANCH, List.of(master.get("411001")));
        verify(areas, org.mockito.Mockito.times(2)).save(any());
        assertThat(done.keptByOther()).containsExactly("411045");
    }

    @Test
    @DisplayName("a booking franchise is a CP that never becomes the delivery branch")
    void booking() {
        app.setFranchiseType(FranchiseType.BOOKING);
        hold("411045", OTHER_BRANCH);
        var done = service.create(ID, request(HUB, row("411001"), row("411045")));
        ArgumentCaptor<CreateBranchCommand> c = ArgumentCaptor.forClass(CreateBranchCommand.class);
        verify(branchService).create(c.capture());
        assertThat(c.getValue().branchType()).isEqualTo(BranchType.CP);
        assertThat(c.getValue().allowDelivery()).isFalse();
        verify(mappingService, never()).addPincodes(any(), any());
        verify(areas, org.mockito.Mockito.times(2)).save(any());
        assertThat(done.deliveryPincodes()).isEmpty();
    }

    @Test
    @DisplayName("only an approved application of the three types, with a tier, and only once")
    void notReady() {
        app.setLocationTier(null);
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001")))).hasMessageContaining("location tier");
        app.setLocationTier(LocationTier.TIER_1);
        app.setFranchiseType(FranchiseType.FRANCHISE);
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001")))).hasMessageContaining("Choose Super");
        app.setFranchiseType(FranchiseType.DELIVERY);
        app.setStatus(PartnerApplicationStatus.KYC_SUBMITTED);
        assertThatThrownBy(() -> service.setup(ID)).hasMessageContaining("must approve");
        app.setStatus(PartnerApplicationStatus.APPROVED);
        app.setBranchId(NEW_BRANCH);
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001")))).hasMessageContaining("already created");
        verify(branchService, never()).create(any());
    }

    @Test
    @DisplayName("every service needs two cut-offs in order; no repeats; every pincode in the master")
    void badRows() {
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001", new ServiceCutoffs(PartnerService.PARCEL, ELEVEN, null)))))
                .hasMessageContaining("both cut-off times");
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001", new ServiceCutoffs(PartnerService.PARCEL, FIVE, FIVE)))))
                .hasMessageContaining("later than the first");
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001"), row("411001")))).hasMessageContaining("twice");
        assertThatThrownBy(() -> service.create(ID, request(null, row("411001"), row("999999"))))
                .hasMessageContaining("Not in the pincode master: 999999");
        verify(branchService, never()).create(any());
    }

    @Test
    @DisplayName("the form starts with the requested pincodes, who holds each, and the e-mail unless it is already a login")
    void setup() {
        PartnerApplicationPincode p = new PartnerApplicationPincode();
        p.setPincode("411045");
        p.services(EnumSet.of(PartnerService.DOCUMENT, PartnerService.PARCEL));
        p.setFirstCutoffTime(ELEVEN);
        PartnerApplicationPincode gone = new PartnerApplicationPincode();
        gone.setPincode("999999");
        gone.services(EnumSet.of(PartnerService.PARCEL));
        when(requested.findByApplication(any(), eq(COMPANY))).thenReturn(List.of(p, gone));
        hold("411045", OTHER_BRANCH);
        var s = service.setup(ID);
        assertThat(s.branchName()).isEqualTo("Rao Logistics");
        assertThat(s.loginEmail()).isEqualTo("Asha@rao.example");
        assertThat(s.pincodes().get(0).place().holderBranchName()).isEqualTo("Baner Branch");
        assertThat(s.pincodes().get(0).services()).hasSize(2).allMatch(x -> x.firstCutoff().equals(ELEVEN) && x.secondCutoff() == null);
        assertThat(s.pincodes().get(1).place()).isNull();

        when(users.findByEmail("asha@rao.example")).thenReturn(Optional.of(new User()));
        assertThat(service.setup(ID).loginEmail()).isNull();
        assertThat(service.setup(ID).loginEmailTaken()).isTrue();
    }

    @Test
    @DisplayName("place search needs three characters and treats % as a letter")
    void search() {
        assertThatThrownBy(() -> service.searchPlaces(ID, " 41 ")).hasMessageContaining("at least 3");
        when(pincodes.searchPlaces(any(), any(), any(), any())).thenReturn(List.of());
        service.searchPlaces(ID, "4110");
        verify(pincodes).searchPlaces(any(), eq("4110%"), eq(""), any());
        service.searchPlaces(ID, "ba%r");
        verify(pincodes).searchPlaces(any(), eq(""), eq("%ba\\%r%"), any());
    }

    @Test
    @DisplayName("refuses a delivery partner's or business client's application")
    void otherKindsRefused() {
        app.setKind(PartnerApplicationKind.BUSINESS_CLIENT);
        assertThatThrownBy(() -> service.setup(ID)).hasMessageContaining("Only franchise");
    }
}
