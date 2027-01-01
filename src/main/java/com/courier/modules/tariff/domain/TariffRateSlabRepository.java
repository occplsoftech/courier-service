package com.courier.modules.tariff.domain;

import com.courier.shared.lookup.RememberedInRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Weight slabs of rate cards, within a company. */
@RememberedInRun
public interface TariffRateSlabRepository extends JpaRepository<TariffRateSlab, UUID> {

    @Query("select s from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " order by s.toZoneId, s.serviceTypeId, s.packageTypeId, s.weightFromKg")
    List<TariffRateSlab> findByCard(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId);

    /** The lane for a whole to zone; a state's, district's or city's own rates are not part of it. */
    @Query("select s from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " and s.toStateId is null and s.toZoneId = :toZoneId and s.serviceTypeId = :serviceTypeId and s.packageTypeId = :packageTypeId"
            + " order by s.weightFromKg")
    List<TariffRateSlab> findLane(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId,
                                  @Param("toZoneId") UUID toZoneId, @Param("serviceTypeId") UUID serviceTypeId,
                                  @Param("packageTypeId") UUID packageTypeId);

    /** The lane for a whole state. */
    @Query("select s from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " and s.toStateId = :stateId and s.toDistrictId is null and s.toCityId is null and s.serviceTypeId = :serviceTypeId"
            + " and s.packageTypeId = :packageTypeId order by s.weightFromKg")
    List<TariffRateSlab> findStateLane(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId,
                                       @Param("stateId") UUID stateId, @Param("serviceTypeId") UUID serviceTypeId,
                                       @Param("packageTypeId") UUID packageTypeId);

    /** The lane for a whole district. */
    @Query("select s from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " and s.toDistrictId = :districtId and s.serviceTypeId = :serviceTypeId and s.packageTypeId = :packageTypeId"
            + " order by s.weightFromKg")
    List<TariffRateSlab> findDistrictLane(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId,
                                          @Param("districtId") UUID districtId, @Param("serviceTypeId") UUID serviceTypeId,
                                          @Param("packageTypeId") UUID packageTypeId);

    /** The lane for one city. */
    @Query("select s from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " and s.toCityId = :cityId and s.serviceTypeId = :serviceTypeId and s.packageTypeId = :packageTypeId"
            + " order by s.weightFromKg")
    List<TariffRateSlab> findCityLane(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId,
                                      @Param("cityId") UUID cityId, @Param("serviceTypeId") UUID serviceTypeId,
                                      @Param("packageTypeId") UUID packageTypeId);

    /** The lane for the city when given, else the district when given, else the state when given, else the to zone. */
    default List<TariffRateSlab> findLaneAt(UUID companyId, UUID cardId, UUID toZoneId, UUID stateId, UUID districtId, UUID cityId,
                                            UUID serviceTypeId, UUID packageTypeId) {
        return cityId != null ? findCityLane(companyId, cardId, cityId, serviceTypeId, packageTypeId)
                : districtId != null ? findDistrictLane(companyId, cardId, districtId, serviceTypeId, packageTypeId)
                : stateId != null ? findStateLane(companyId, cardId, stateId, serviceTypeId, packageTypeId)
                : findLane(companyId, cardId, toZoneId, serviceTypeId, packageTypeId);
    }

    /** Whether a card has any rate for the whole of a to zone — a card that prices a Region does not borrow the zone's rates. */
    @Query("select count(s) > 0 from TariffRateSlab s where s.companyId = :companyId and s.rateCardId = :cardId"
            + " and s.toStateId is null and s.toZoneId = :zoneId")
    boolean existsByCardAndToZone(@Param("companyId") UUID companyId, @Param("cardId") UUID cardId,
                                  @Param("zoneId") UUID zoneId);

    @Query("select count(s) > 0 from TariffRateSlab s where s.companyId = :companyId and s.toZoneId = :zoneId")
    boolean existsByToZone(@Param("companyId") UUID companyId, @Param("zoneId") UUID zoneId);
}
