package com.courier.modules.tracking.application;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Nightly 30-day retention for location history; cross-company, no {@code CompanyContext} bound. */
@Component
@RequiredArgsConstructor
public class LocationPurgeJob {

    private final LocationService locationService;

    @Scheduled(cron = "0 30 2 * * *", zone = "Asia/Kolkata")
    public void run() {
        locationService.purgeExpired();
    }
}
