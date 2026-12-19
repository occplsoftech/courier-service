package com.courier.modules.master.infrastructure;

import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.shared.company.CompanyContext;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MasterNetworkCoverageDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @AfterEach
    void clear() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("pending changes are written under the caller's company before the platform pincode read (dispatch: Cross-company update blocked for Manifest)")
    void flushesUnderTheCallersCompanyFirst() {
        PincodeRepository pincodes = mock(PincodeRepository.class);
        ServiceTypeRepository serviceTypes = mock(ServiceTypeRepository.class);
        PackageTypeRepository packageTypes = mock(PackageTypeRepository.class);
        EntityManager em = mock(EntityManager.class);
        UUID serviceTypeId = UUID.randomUUID();
        UUID packageTypeId = UUID.randomUUID();
        when(serviceTypes.findByIdWithinCompany(serviceTypeId, COMPANY)).thenReturn(Optional.of(mock(ServiceType.class)));
        when(packageTypes.findByIdWithinCompany(packageTypeId, COMPANY)).thenReturn(Optional.of(mock(PackageType.class)));
        when(em.isJoinedToTransaction()).thenReturn(true);
        List<UUID> companyAtFlush = new ArrayList<>();
        doAnswer(i -> companyAtFlush.add(CompanyContext.getCompanyId().orElse(null))).when(em).flush();
        when(pincodes.findByCodeWithinCompany(anyString(), any())).thenReturn(Optional.empty());
        CompanyContext.setCompanyId(COMPANY);

        var result = new MasterNetworkCoverageDirectory(pincodes, serviceTypes, packageTypes, em)
                .coverage("411032", serviceTypeId, packageTypeId);

        assertThat(result).isEmpty();
        assertThat(companyAtFlush).containsExactly(COMPANY);
        InOrder order = inOrder(em, pincodes);
        order.verify(em).flush();
        order.verify(pincodes).findByCodeWithinCompany("411032", GlobalMasters.PLATFORM_COMPANY_ID);
        assertThat(CompanyContext.getCompanyId()).contains(COMPANY);
    }
}
