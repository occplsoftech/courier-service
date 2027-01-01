package com.courier.modules.master.domain;

import com.courier.shared.lookup.RememberedInRun;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Pincodes.
 *
 * <p>The leaf of the hierarchy, so it is only ever counted <i>by</i> an area's delete
 * check, never the one doing the counting.
 */
@RememberedInRun
public interface PincodeRepository extends MasterDataRepository<Pincode> {

    long countByCompanyIdAndAreaId(UUID companyId, UUID areaId);

    List<Pincode> findByCompanyIdAndAreaIdOrderByCodeAsc(UUID companyId, UUID areaId);

    List<Pincode> findByCompanyIdAndCodeIn(UUID companyId, java.util.Collection<String> codes);

    /** A pincode with the names of where it is. {@code area}: the matched area when the search was by name. */
    interface Place {
        UUID getId();

        String getCode();

        boolean isServiceable();

        String getArea();

        String getTaluka();

        String getDistrict();

        String getState();
    }

    /**
     * Active pincodes starting with {@code prefix}, or in an area, taluka (city) or district named like {@code text}. Pass
     * an unmatchable value (such as an empty string) for the one not searched by.
     */
    @Query("""
            select p.id as id, p.code as code, p.serviceable as serviceable,
                   coalesce((select min(x.name) from PincodeArea pa join Area x on x.id = pa.areaId
                             where pa.companyId = :companyId and pa.pincodeId = p.id and x.name like :text), a.name) as area,
                   c.name as taluka, d.name as district, s.name as state
            from Pincode p
            left join Area a on a.id = p.areaId
            left join City c on c.id = a.cityId
            left join District d on d.id = c.districtId
            left join State s on s.id = d.stateId
            where p.companyId = :companyId and p.status = com.courier.modules.master.domain.MasterStatus.ACTIVE
              and (p.code like :prefix or a.name like :text or c.name like :text or d.name like :text
                   or p.id in (select pa.pincodeId from PincodeArea pa join Area x on x.id = pa.areaId
                               where pa.companyId = :companyId and x.name like :text))
            order by p.code
            """)
    List<Place> searchPlaces(@Param("companyId") UUID companyId, @Param("prefix") String prefix, @Param("text") String text,
                             Pageable page);

    @Query("""
            select p.id as id, p.code as code, p.serviceable as serviceable, a.name as area, c.name as taluka,
                   d.name as district, s.name as state
            from Pincode p
            left join Area a on a.id = p.areaId
            left join City c on c.id = a.cityId
            left join District d on d.id = c.districtId
            left join State s on s.id = d.stateId
            where p.companyId = :companyId and p.code in :codes
            """)
    List<Place> findPlaces(@Param("companyId") UUID companyId, @Param("codes") java.util.Collection<String> codes);

    interface Code {
        UUID getId();

        String getCode();
    }

    @Query("select p.id as id, p.code as code from Pincode p where p.companyId = :companyId and p.id in :ids")
    List<Code> findCodes(@Param("companyId") UUID companyId, @Param("ids") java.util.Collection<UUID> ids);

    /** ODA for a parcel service, serviceable, and no distance on file. */
    @Query("""
            select p.code from Pincode p
            where p.companyId = :companyId and p.serviceable = true and p.distanceKm is null
              and (p.surfaceOda = true or p.airOda = true or p.airCargoOda = true or p.surfaceCargoOda = true or p.premiumOda = true)
            order by p.code
            """)
    List<String> findOdaWithoutDistance(@Param("companyId") UUID companyId);
}
