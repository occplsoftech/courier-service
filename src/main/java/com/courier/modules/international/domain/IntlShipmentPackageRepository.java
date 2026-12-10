package com.courier.modules.international.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface IntlShipmentPackageRepository extends JpaRepository<IntlShipmentPackage, UUID> {

    @Query("select p from IntlShipmentPackage p where p.intlShipmentId = :shipmentId order by p.lineNo")
    List<IntlShipmentPackage> findByShipment(@Param("shipmentId") UUID shipmentId);
}
