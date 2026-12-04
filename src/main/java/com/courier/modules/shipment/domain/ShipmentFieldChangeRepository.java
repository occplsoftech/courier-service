package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ShipmentFieldChangeRepository extends JpaRepository<ShipmentFieldChange, UUID> {
}
