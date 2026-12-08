package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BookingRequestRepository extends JpaRepository<BookingRequest, UUID> {

    Optional<BookingRequest> findByCompanyIdAndUserIdAndIdempotencyKey(UUID companyId, UUID userId, String idempotencyKey);
}
