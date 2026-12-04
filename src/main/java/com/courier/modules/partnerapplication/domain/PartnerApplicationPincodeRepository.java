package com.courier.modules.partnerapplication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PartnerApplicationPincodeRepository extends JpaRepository<PartnerApplicationPincode, UUID> {

    @Query("select p from PartnerApplicationPincode p where p.companyId = :companyId and p.applicationId = :applicationId "
            + "order by p.pincode asc")
    List<PartnerApplicationPincode> findByApplication(@Param("applicationId") UUID applicationId, @Param("companyId") UUID companyId);
}
