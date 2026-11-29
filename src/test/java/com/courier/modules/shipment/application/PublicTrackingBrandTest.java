package com.courier.modules.shipment.application;

import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The public tracking page shows the company the shipment belongs to, not the platform's own name. */
class PublicTrackingBrandTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final UUID companyId = UUID.randomUUID();

    private PublicTrackingServiceImpl service() {
        return new PublicTrackingServiceImpl(shipments,
                mock(com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository.class),
                mock(com.courier.modules.shipment.domain.ShipmentAssetRepository.class),
                mock(com.courier.modules.pod.domain.PodVerificationRepository.class),
                mock(com.courier.modules.support.domain.TicketRepository.class),
                mock(com.courier.modules.support.domain.TicketCategoryRepository.class),
                mock(com.courier.modules.support.domain.TicketStatusHistoryRepository.class),
                mock(com.courier.modules.support.domain.CompanyTicketSequenceRepository.class),
                mock(com.courier.modules.company.domain.BranchRepository.class), companies,
                mock(com.courier.modules.shipment.application.storage.FileStoragePort.class),
                mock(PublicTrackVerificationLimiter.class), Optional.empty());
    }

    private void shipment() {
        Shipment s = Shipment.builder().trackingNumber("708414").shipmentNumber("708414").status(ShipmentStatus.DELIVERED).build();
        s.setId(UUID.randomUUID());
        s.setCompanyId(companyId);
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("708414")).thenReturn(List.of(s));
    }

    private Company company(String logoDataUrl, String logoLink) {
        Company c = new Company();
        c.setCompanyName("OCCPL COURIER");
        c.setLogoDataUrl(logoDataUrl);
        c.setLogo(logoLink);
        return c;
    }

    @Test
    @DisplayName("the uploaded logo and the company name come with the tracking answer")
    void uploadedLogo() {
        shipment();
        when(companies.findByCompanyId(companyId)).thenReturn(Optional.of(company("data:image/png;base64,AAAA", "https://x/logo.png")));
        var r = service().track("708414");
        assertThat(r.companyName()).isEqualTo("OCCPL COURIER");
        assertThat(r.companyLogo()).isEqualTo("data:image/png;base64,AAAA");
    }

    @Test
    @DisplayName("without an uploaded logo, the logo link on the company record; without either, none")
    void logoLinkThenNone() {
        shipment();
        when(companies.findByCompanyId(companyId)).thenReturn(Optional.of(company(null, " https://x/logo.png ")));
        assertThat(service().track("708414").companyLogo()).isEqualTo("https://x/logo.png");
        when(companies.findByCompanyId(companyId)).thenReturn(Optional.of(company(" ", null)));
        var r = service().track("708414");
        assertThat(r.companyLogo()).isNull();
        assertThat(r.companyName()).isEqualTo("OCCPL COURIER");
    }
}
