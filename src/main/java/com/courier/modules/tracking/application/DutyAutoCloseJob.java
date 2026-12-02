package com.courier.modules.tracking.application;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Closes duty sessions left open more than 16 h (a forgotten "end duty"). Runs with no
 * {@code CompanyContext} bound, cross-company, same shape as {@code FollowUpSweepJob};
 * {@link DutyService#autoCloseExpired()} binds each session's company for its own write.
 */
@Component
@RequiredArgsConstructor
public class DutyAutoCloseJob {

    private final DutyService dutyService;

    @Scheduled(fixedDelayString = "600000", initialDelayString = "120000")
    public void run() {
        dutyService.autoCloseExpired();
    }
}
