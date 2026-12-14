package com.courier.modules.forwarding.shipway.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/** Every 15 minutes: partner status from Shipway for every company that has switched Shipway on. One company's failure never stops the others. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipwaySyncJob {

    private final ShipwaySyncService sync;

    @Scheduled(fixedDelayString = "${app.shipway.job-delay-ms:900000}", initialDelayString = "300000")
    public void run() {
        for (UUID companyId : sync.enabledCompanies()) {
            try {
                sync.syncCompany(companyId, Instant.now());
            } catch (RuntimeException e) {
                log.error("Shipway run for company {} failed", companyId, e);
            }
        }
    }
}
