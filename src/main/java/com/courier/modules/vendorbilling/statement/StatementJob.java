package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.YearMonth;
import java.util.UUID;

/**
 * On the 1st (India), drafts last month's statement for every partner with something to bill. Drafts only: nothing
 * is sent, approved or paid. Running it again (or generating by hand first) creates nothing twice.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StatementJob {

    private final StatementService service;
    private final BillingPartnerRepository partners;

    @Scheduled(cron = "${vendor-billing.statements.cron:0 20 3 1 * *}", zone = "Asia/Kolkata")
    public void run() {
        YearMonth last = YearMonth.from(StatementService.today()).minusMonths(1);
        for (UUID company : partners.findCompaniesWithPartners()) {
            try {
                StatementService.Generated g = CompanyContext.runAs(company, () -> service.generateNow(last, null));
                log.info("Partner statements for {} in company {}: {} drafted, {} already there, {} unpriced line(s) waiting",
                        last, company, g.created(), g.existing(), g.unpriced());
            } catch (Exception e) {
                log.error("Partner statements for {} failed in company {}", last, company, e);
            }
        }
    }
}
