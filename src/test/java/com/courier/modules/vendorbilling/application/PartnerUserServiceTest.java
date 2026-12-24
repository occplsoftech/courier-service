package com.courier.modules.vendorbilling.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.manifest.application.CoLoaderService;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.vendorbilling.application.PartnerUserService.LinkCommand;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUser;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUserRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PartnerUserServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private final PartnerDeliveryUserRepository links = mock(PartnerDeliveryUserRepository.class);
    private final CompanyUserRepository users = mock(CompanyUserRepository.class);
    private final CoLoaderService coLoaderService = mock(CoLoaderService.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final BillingPartnerRepository partners = mock(BillingPartnerRepository.class);
    private final BillingPartnerService partnerService = mock(BillingPartnerService.class);
    private final CostLineService costLines = mock(CostLineService.class);
    private final PartnerUserService service = new PartnerUserService(links, users, coLoaderService, mock(CoLoaderRepository.class),
            branches, partners, partnerService, costLines, mock(AuditService.class));

    private final UUID userId = UUID.randomUUID();
    private final CoLoader onTime = new CoLoader();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        User user = User.builder().email("mohan@ontime.test").mobile("9000000009").build();
        when(users.findByIdWithinCompany(userId, COMPANY)).thenReturn(Optional.of(user));
        when(links.findByUser(any(), any())).thenReturn(Optional.empty());
        when(partners.findByCoLoader(any(), any())).thenReturn(Optional.empty());
        when(partners.findByVendorBranch(any(), any())).thenReturn(Optional.empty());
        when(costLines.recordForDeliveryUser(any(), any())).thenReturn(new int[] {2, 34});
        onTime.setId(UUID.randomUUID());
        onTime.setName("On Time Express");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void aNewCoLoaderIsAddedWithItsPayeeAndPastDeliveriesAreCosted() {
        when(coLoaderService.create("On Time Express", null, "9000000009", null)).thenReturn(onTime);
        LocalDate from = TODAY.minusDays(62);

        var r = service.link(userId, new LinkCommand(PartnerRole.CO_LOADER, null, "On Time Express", null, from));

        ArgumentCaptor<PartnerDeliveryUser> saved = ArgumentCaptor.forClass(PartnerDeliveryUser.class);
        verify(links).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(userId);
        assertThat(saved.getValue().getCoLoaderId()).isEqualTo(onTime.getId());
        assertThat(saved.getValue().getVendorBranchId()).isNull();
        ArgumentCaptor<PartnerCommand> payee = ArgumentCaptor.forClass(PartnerCommand.class);
        verify(partnerService).create(payee.capture());
        assertThat(payee.getValue().coLoaderId()).isEqualTo(onTime.getId());
        assertThat(payee.getValue().name()).isEqualTo("On Time Express");
        verify(costLines).recordForDeliveryUser(userId, from);
        assertThat(r.priced()).isEqualTo(2);
        assertThat(r.unpriced()).isEqualTo(34);
        assertThat(r.link().partnerName()).isEqualTo("On Time Express");
    }

    @Test
    void anExistingCoLoaderWithAPayeeIsReusedAndNoDateMeansToday() {
        when(coLoaderService.requireActive(onTime.getId())).thenReturn(onTime);
        when(partners.findByCoLoader(COMPANY, onTime.getId())).thenReturn(Optional.of(new BillingPartner()));
        service.link(userId, new LinkCommand(PartnerRole.CO_LOADER, onTime.getId(), " ", null, null));
        verify(partnerService, never()).create(any());
        verify(costLines).recordForDeliveryUser(userId, TODAY);
    }

    @Test
    void changingCoLoaderToVendorClearsTheCoLoader() {
        PartnerDeliveryUser l = new PartnerDeliveryUser();
        l.setUserId(userId);
        l.setCoLoaderId(onTime.getId());
        when(links.findByUser(COMPANY, userId)).thenReturn(Optional.of(l));
        Branch b = branch(BranchType.PICKUP_DELIVERY_PARTNER);
        service.link(userId, new LinkCommand(PartnerRole.VENDOR, null, null, b.getId(), TODAY));
        assertThat(l.getCoLoaderId()).isNull();
        assertThat(l.getVendorBranchId()).isEqualTo(b.getId());
    }

    @Test
    void refusesAnOwnBranchBadDatesNoChoiceAndAnUnknownUser() {
        Branch own = branch(BranchType.BRANCH);
        refused(new LinkCommand(PartnerRole.VENDOR, null, null, own.getId(), TODAY), "not a Pickup-Delivery Partner");
        refused(new LinkCommand(PartnerRole.VENDOR, null, null, null, TODAY), "Choose the vendor");
        refused(new LinkCommand(PartnerRole.CO_LOADER, null, null, null, TODAY), "Choose the co-loader");
        refused(new LinkCommand(PartnerRole.CO_LOADER, onTime.getId(), null, null, TODAY.plusDays(1)), "up to today");
        refused(new LinkCommand(PartnerRole.CO_LOADER, onTime.getId(), null, null, TODAY.minusDays(63)), "62 days");
        refused(new LinkCommand(null, null, null, null, null), "vendor or co-loader");
        assertThatThrownBy(() -> service.link(UUID.randomUUID(), new LinkCommand(PartnerRole.CO_LOADER, onTime.getId(), null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void theListNamesEachUserAndLeavesOutADeletedOne() {
        PartnerDeliveryUser mohan = new PartnerDeliveryUser();
        mohan.setUserId(userId);
        mohan.setVendorBranchId(branch(BranchType.PICKUP_DELIVERY_PARTNER).getId());
        PartnerDeliveryUser gone = new PartnerDeliveryUser();
        gone.setUserId(UUID.randomUUID());
        gone.setCoLoaderId(onTime.getId());
        when(links.findAllInCompany(COMPANY)).thenReturn(List.of(mohan, gone));
        User user = User.builder().displayName("Mohan - On Time Express").build();
        user.setId(userId);
        when(users.findAllByIdInWithinCompany(any(), any())).thenReturn(List.of(user));

        var list = service.list();

        assertThat(list).hasSize(1);
        assertThat(list.get(0).userName()).isEqualTo("Mohan - On Time Express");
        assertThat(list.get(0).partnerName()).isEqualTo("Nagpur Partner");
    }

    private void refused(LinkCommand c, String message) {
        assertThatThrownBy(() -> service.link(userId, c)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(message);
    }

    private Branch branch(BranchType type) {
        Branch b = new Branch();
        b.setId(UUID.randomUUID());
        b.setBranchName("Nagpur Partner");
        b.setBranchType(type);
        when(branches.findByIdWithinCompany(b.getId(), COMPANY)).thenReturn(Optional.of(b));
        return b;
    }
}
