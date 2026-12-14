package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier;
import com.courier.modules.forwarding.shipway.domain.ShipwayUserCourierRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Courier Integrations → Shipway: which Shipway courier each forwarding delivery user ("Dns Bluedart") stands for. */
@Service
@RequiredArgsConstructor
public class ShipwayUserCourierService {

    private final ShipwayUserCourierRepository repository;

    @Transactional(readOnly = true)
    public List<ShipwayUserCourier> list() {
        return repository.findAllWithinCompany(CompanyContext.requireCompanyId());
    }

    @Transactional
    public ShipwayUserCourier set(UUID userId, Integer carrierId, String carrierName) {
        if (userId == null) {
            throw new BusinessRuleException("Choose the delivery user.");
        }
        if (carrierId == null || carrierId <= 0) {
            throw new BusinessRuleException("Choose the user's Shipway courier.");
        }
        UUID companyId = CompanyContext.requireCompanyId();
        ShipwayUserCourier m = repository.findByUserWithinCompany(userId, companyId).orElseGet(() -> {
            ShipwayUserCourier n = new ShipwayUserCourier();
            n.setUserId(userId);
            return n;
        });
        m.setCarrierId(carrierId);
        String name = carrierName == null ? null : carrierName.trim();
        m.setCarrierName(name == null || name.isEmpty() ? null : name.length() > 80 ? name.substring(0, 80) : name);
        return repository.save(m);
    }

    @Transactional
    public void remove(UUID userId) {
        repository.deleteByUserWithinCompany(userId, CompanyContext.requireCompanyId());
    }
}
