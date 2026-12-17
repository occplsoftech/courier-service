package com.courier.modules.company.application;

import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The company's own address, edited by its company admin (Settings → General → Company address). The same fields a
 * super admin edits on the company record; printed on every letterhead (consignment note / bilty, DRS, manifest …)
 * through {@code GET /company-profile}.
 */
@Service
@RequiredArgsConstructor
public class CompanyAddressService {

    private static final String ENTITY = "Company";

    private final CompanyRepository repository;
    private final AuditService auditService;

    /** The address to save; a blank field is stored as empty (null). */
    public record Address(String addressLine1, String addressLine2, String city, String state, String postalCode) {
    }

    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public void update(Address a) {
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. The address belongs to a company."));
        Company company = repository.findByCompanyId(companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, companyId));
        company.setAddressLine1(clean(a.addressLine1()));
        company.setAddressLine2(clean(a.addressLine2()));
        company.setCity(clean(a.city()));
        company.setState(clean(a.state()));
        company.setPostalCode(clean(a.postalCode()));
        repository.save(company);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("address", "updated");
        auditService.record(AuditAction.COMPANY_UPDATED, ENTITY, companyId, details);
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
