package com.courier.modules.customerpricing.application;

import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.customerpricing.domain.PricingZoneRepository;
import com.courier.modules.customerpricing.domain.StructureRate;
import com.courier.modules.customerpricing.domain.StructureRateRepository;
import com.courier.modules.customerpricing.domain.ZoneLocation;
import com.courier.modules.customerpricing.domain.ZoneLocationRepository;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneRateRepository;
import com.courier.modules.customerpricing.domain.ZoneRateSlab;
import com.courier.modules.customerpricing.domain.ZoneRateSlabRepository;
import com.courier.modules.customerpricing.domain.ZoneStatus;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Copies a business customer's older rates (pricing zones with their cards, and the rate structure) to another customer. A
 * booking uses these before the customer's rate card, so copying the cards alone would price the other customer differently.
 * Callers check who may do it.
 */
@Service
@RequiredArgsConstructor
public class ZonedRateCopyService {

    private final PricingZoneRepository zones;
    private final ZoneLocationRepository locations;
    private final ZoneRateRepository rates;
    private final ZoneRateSlabRepository slabs;
    private final StructureRateRepository structure;
    private final PricingZoneService zoneService;

    /** Active pricing zones and rate structure rows of a customer. */
    public record Counts(int zones, int structureRates) {
        public boolean none() {
            return zones == 0 && structureRates == 0;
        }
    }

    @Transactional(readOnly = true)
    public Counts count(UUID companyId, UUID customerId) {
        return new Counts(zones.search(companyId, customerId, ZoneStatus.ACTIVE, null).size(),
                structure.findByCustomer(companyId, customerId).size());
    }

    /** {@code to}'s zones and structure become {@code from}'s active ones; what {@code to} had is deleted. */
    @Transactional
    public void replace(UUID companyId, UUID from, UUID to) {
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        zones.search(companyId, to, null, null).forEach(z -> zoneService.delete(z.getId()));
        List<StructureRate> old = structure.findByCustomer(companyId, to);
        old.forEach(r -> r.softDelete(actor));
        structure.saveAllAndFlush(old);

        for (PricingZone z : zones.search(companyId, from, ZoneStatus.ACTIVE, null)) {
            UUID zoneId = zones.save(PricingZone.builder().customerId(to).zoneName(z.getZoneName()).description(z.getDescription())
                    .build()).getId();
            locations.saveAll(locations.findByZone(companyId, z.getId()).stream().map(l -> ZoneLocation.builder().zoneId(zoneId)
                    .customerId(to).districtId(l.getDistrictId()).cityId(l.getCityId()).build()).toList());
            for (ZoneRate r : rates.findAllByZone(companyId, z.getId())) {
                UUID rateId = rates.save(ZoneRate.builder().zoneId(zoneId).customerId(to).serviceTypeId(r.getServiceTypeId())
                        .minChargeableWeight(r.getMinChargeableWeight()).minFreight(r.getMinFreight()).slabMode(r.getSlabMode())
                        .docketCharge(r.getDocketCharge()).mathadiCharge(r.getMathadiCharge()).packCharge(r.getPackCharge())
                        .odaCharge(r.getOdaCharge()).fuelSurchargePercent(r.getFuelSurchargePercent()).fovPercent(r.getFovPercent())
                        .ratePerPackage(r.getRatePerPackage()).effectiveFrom(r.getEffectiveFrom()).effectiveTo(r.getEffectiveTo())
                        .status(r.getStatus()).build()).getId();
                slabs.saveAll(slabs.findByRate(companyId, r.getId()).stream().map(s -> ZoneRateSlab.builder().rateId(rateId)
                        .minWeight(s.getMinWeight()).maxWeight(s.getMaxWeight()).ratePerKg(s.getRatePerKg())
                        .fixedRate(s.isFixedRate()).build()).toList());
            }
        }
        structure.saveAll(structure.findByCustomer(companyId, from).stream().map(r -> StructureRate.builder().customerId(to)
                .serviceTypeId(r.getServiceTypeId()).originRegion(r.getOriginRegion()).destinationGroup(r.getDestinationGroup())
                .ratePerKg(r.getRatePerKg()).minChargeableKg(r.getMinChargeableKg()).build()).toList());
        zones.flush();
    }
}
