package com.courier.modules.international.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IntlShipmentRepository extends JpaRepository<IntlShipment, UUID> {

    @Query("select s from IntlShipment s where s.companyId = :companyId and s.id = :id")
    Optional<IntlShipment> findWithinCompany(@Param("companyId") UUID companyId, @Param("id") UUID id);

    @Query("select count(s) > 0 from IntlShipment s where s.companyId = :companyId and upper(s.awbNo) = upper(:awbNo)")
    boolean awbTaken(@Param("companyId") UUID companyId, @Param("awbNo") String awbNo);

    /** Bookings of a period, newest first; branch null = every branch; q matches AWB, forward no or a name. */
    @Query("""
            select s from IntlShipment s
            where s.companyId = :companyId and (:branchId is null or s.branchId = :branchId)
              and s.bookingDate between :from and :to
              and (:q is null or upper(s.awbNo) like :q or upper(s.forwardNo) like :q
                   or upper(s.consignerName) like :q or upper(s.consigneeName) like :q)
            order by s.bookingDate desc, s.createdAt desc
            """)
    List<IntlShipment> search(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                              @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("q") String q);

    List<IntlShipment> findAllByCompanyIdAndBranchIdAndBookingDateBetween(UUID companyId, UUID branchId,
                                                                          LocalDate from, LocalDate to);
}
