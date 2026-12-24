package com.courier.modules.pincodedemand.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PincodePlanRepository extends JpaRepository<PincodePlan, UUID> {

    List<PincodePlan> findByCompanyId(UUID companyId);

    Optional<PincodePlan> findByCompanyIdAndPincode(UUID companyId, String pincode);

    /** Every company's plans to switch on by {@code today}, for the daily job. */
    @Query("select p from PincodePlan p where p.status = com.courier.modules.pincodedemand.domain.PincodePlanStatus.PLANNED "
            + "and p.startsOn <= :today order by p.companyId, p.pincode")
    List<PincodePlan> findDue(@Param("today") LocalDate today);
}
