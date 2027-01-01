package com.courier.modules.charge.domain;

import com.courier.shared.lookup.RememberedInRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

@RememberedInRun
public interface CustomerBookingSettingRepository extends JpaRepository<CustomerBookingSetting, UUID> {

    /** Every customer's settings rows in the company. */
    @Query("select s from CustomerBookingSetting s where s.companyId = :companyId")
    List<CustomerBookingSetting> findAllOfCompany(@Param("companyId") UUID companyId);

    /** Every settings row of one customer (All Modes and per service type). */
    @Query("select s from CustomerBookingSetting s where s.companyId = :companyId and s.customerId = :customerId")
    List<CustomerBookingSetting> findForCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);
}
