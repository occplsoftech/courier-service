package com.courier.modules.tracking.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AttendanceSettingsRepository extends JpaRepository<AttendanceSettings, UUID> {

    Optional<AttendanceSettings> findByCompanyId(UUID companyId);
}
