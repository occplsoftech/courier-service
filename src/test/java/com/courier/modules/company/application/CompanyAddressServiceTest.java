package com.courier.modules.company.application;

import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompanyAddressServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final CompanyRepository repository = mock(CompanyRepository.class);
    private final CompanyAddressService service = new CompanyAddressService(repository, mock(AuditService.class));

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("saves the address on the caller's own company, trimmed, blanks cleared")
    void savesOwnCompanyAddress() {
        CompanyContext.setCompanyId(COMPANY);
        Company company = new Company();
        company.setAddressLine2("old line 2");
        when(repository.findByCompanyId(COMPANY)).thenReturn(Optional.of(company));

        service.update(new CompanyAddressService.Address(" Office 5, FC Road ", "  ", "Pune", "Maharashtra", " 411004 "));

        assertThat(company.getAddressLine1()).isEqualTo("Office 5, FC Road");
        assertThat(company.getAddressLine2()).isNull();
        assertThat(company.getCity()).isEqualTo("Pune");
        assertThat(company.getState()).isEqualTo("Maharashtra");
        assertThat(company.getPostalCode()).isEqualTo("411004");
        verify(repository).save(company);
    }

    @Test
    @DisplayName("refused when no company is bound to the request")
    void noCompanyRefused() {
        assertThatThrownBy(() -> service.update(new CompanyAddressService.Address("a", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("an unknown company is a not-found, nothing saved")
    void unknownCompany() {
        CompanyContext.setCompanyId(COMPANY);
        when(repository.findByCompanyId(COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(new CompanyAddressService.Address("a", null, null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
    }
}
