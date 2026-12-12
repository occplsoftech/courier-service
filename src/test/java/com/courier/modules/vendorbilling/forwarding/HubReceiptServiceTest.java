package com.courier.modules.vendorbilling.forwarding;

import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BoxExceptionKind;
import com.courier.modules.vendorbilling.domain.ManifestBoxException;
import com.courier.modules.vendorbilling.domain.ManifestBoxExceptionRepository;
import com.courier.modules.vendorbilling.portal.PartnerPortalAccess;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HubReceiptServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();

    private final ManifestRepository manifests = mock(ManifestRepository.class);
    private final ManifestService manifestService = mock(ManifestService.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentBoxService boxService = mock(ShipmentBoxService.class);
    private final ShipmentBoxRepository boxes = mock(ShipmentBoxRepository.class);
    private final ManifestBoxExceptionRepository exceptions = mock(ManifestBoxExceptionRepository.class);
    private final PartnerPortalAccess access = mock(PartnerPortalAccess.class);
    private final List<ManifestBoxException> saved = new ArrayList<>();
    private HubReceiptService service;
    private Manifest manifest;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new HubReceiptService(manifests, manifestService, shipments, boxService, boxes, exceptions,
                mock(BranchRepository.class), mock(CoLoaderRepository.class), access, mock(AuditService.class));
        manifest = Manifest.builder().manifestNumber("MFT-1").bookingBranchId(UUID.randomUUID()).vendorBranchId(HUB)
                .status(ManifestStatus.DISPATCHED).build();
        manifest.setId(UUID.randomUUID());
        manifest.setCompanyId(COMPANY);
        when(manifests.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        // AWB1 has two boxes, AWB2 one.
        Shipment a = shipment("AWB1", 2);
        Shipment b = shipment("AWB2", 1);
        when(shipments.findAllByCompanyIdAndManifestIdIn(COMPANY, List.of(manifest.getId()))).thenReturn(List.of(b, a));
        when(exceptions.save(any())).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(boxes.findActiveByLabel(any(), any())).thenReturn(Optional.empty());
        BillingPartner p = new BillingPartner();
        p.setVendorBranchId(HUB);
        when(access.callerPartner()).thenReturn(Optional.of(p));
        signIn(Roles.BRANCH_MANAGER);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String... roles) {
        var u = new AuthenticatedUser(USER, COMPANY, "v@test", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    private Shipment shipment(String awb, int n) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber(awb);
        List<ShipmentBox> bs = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            ShipmentBox x = new ShipmentBox();
            x.setId(UUID.randomUUID());
            x.setShipmentId(s.getId());
            x.setBoxNo(i);
            x.setLabel(ShipmentBox.labelOf(awb, i));
            x.setStatus(ShipmentBoxStatus.ACTIVE);
            bs.add(x);
        }
        when(boxService.ensure(s.getId())).thenReturn(bs);
        return s;
    }

    @Test
    void allBoxesScannedInMeansNoExceptions() {
        HubReceiptService.Receipt r = service.receive(manifest.getId(), List.of("awb1-001", " AWB1-002 ", "AWB2"));

        assertThat(r.expected()).isEqualTo(3);
        assertThat(r.received()).isEqualTo(3);
        assertThat(r.shortLabels()).isEmpty();
        assertThat(r.excessLabels()).isEmpty();
        assertThat(saved).isEmpty();
        verify(manifestService).markHubReceived(manifest.getId(), USER);
    }

    @Test
    void missingBoxesAreShortAndStrangersExcess() {
        HubReceiptService.Receipt r = service.receive(manifest.getId(), List.of("AWB1-001", "AWB1-001", "AWB9-001", "AWB1"));

        assertThat(r.received()).isEqualTo(1);
        assertThat(r.shortLabels()).containsExactly("AWB1-002", "AWB2-001");
        // A bare number counts as a box only for a one-box shipment: AWB1 has two.
        assertThat(r.excessLabels()).containsExactly("AWB9-001", "AWB1");
        assertThat(saved).extracting(ManifestBoxException::getKind)
                .containsExactly(BoxExceptionKind.SHORT, BoxExceptionKind.SHORT, BoxExceptionKind.EXCESS, BoxExceptionKind.EXCESS);
        assertThat(saved.get(0).getBoxId()).isNotNull();
    }

    @Test
    void onlyTheManifestsOwnHubOnceAndWithAScan() {
        assertThatThrownBy(() -> service.receive(manifest.getId(), List.of(" ")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Scan at least one box");

        BillingPartner other = new BillingPartner();
        other.setVendorBranchId(UUID.randomUUID());
        when(access.callerPartner()).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.receive(manifest.getId(), List.of("AWB2")))
                .isInstanceOf(ForbiddenException.class).hasMessageContaining("not coming to your hub");

        signIn(Roles.COMPANY_ADMIN); // admins act for co-loaders and vendors without logins
        manifest.setHubReceivedAt(Instant.now());
        assertThatThrownBy(() -> service.receive(manifest.getId(), List.of("AWB2")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already checked in");
        verify(manifestService, never()).markHubReceived(any(), any());
    }

    @Test
    void anAdminResolvesAnExceptionOnceWithAReason() {
        ManifestBoxException e = new ManifestBoxException();
        e.setId(UUID.randomUUID());
        e.setManifestId(manifest.getId());
        e.setKind(BoxExceptionKind.SHORT);
        e.setLabel("AWB2-001");
        when(exceptions.findWithinCompany(e.getId(), COMPANY)).thenReturn(Optional.of(e));
        signIn(Roles.COMPANY_ADMIN);

        assertThatThrownBy(() -> service.resolve(e.getId(), "  ")).isInstanceOf(BusinessRuleException.class);
        HubReceiptService.ExceptionView v = service.resolve(e.getId(), "Found in the next truck");
        assertThat(v.resolution()).isEqualTo("Found in the next truck");
        assertThat(v.manifestNumber()).isEqualTo("MFT-1");
        assertThat(e.getResolvedBy()).isEqualTo(USER);
        assertThatThrownBy(() -> service.resolve(e.getId(), "again")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already resolved");
        verify(exceptions).save(eq(e));
    }
}
