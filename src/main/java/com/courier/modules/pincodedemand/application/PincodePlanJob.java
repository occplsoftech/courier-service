package com.courier.modules.pincodedemand.application;

import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.pincodedemand.domain.PincodePlan;
import com.courier.modules.pincodedemand.domain.PincodePlanRepository;
import com.courier.modules.pincodedemand.domain.PincodePlanStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Early each day (India), switches on the PIN codes planned for today or earlier: a day the server was down is caught up.
 * Each PIN code is its own transaction; one that cannot be switched on is marked FAILED with the reason and is not retried.
 */
@Slf4j
@Component
public class PincodePlanJob {

    private record Receiver(UUID companyId, UUID branchId) {
    }

    private final PincodePlanRepository plans;
    private final PincodeRepository pincodes;
    private final BranchRepository branches;
    private final BranchPincodeMappingRepository mappings;
    private final PincodePlanNotifier notifier;
    private final AuditService auditService;
    private final TransactionTemplate tx;

    public PincodePlanJob(PincodePlanRepository plans, PincodeRepository pincodes, BranchRepository branches,
                          BranchPincodeMappingRepository mappings, PincodePlanNotifier notifier, AuditService auditService,
                          PlatformTransactionManager txManager) {
        this.plans = plans;
        this.pincodes = pincodes;
        this.branches = branches;
        this.mappings = mappings;
        this.notifier = notifier;
        this.auditService = auditService;
        this.tx = new TransactionTemplate(txManager);
    }

    @Scheduled(cron = "${app.pincode-plans.cron:0 5 0 * * *}", zone = "Asia/Kolkata")
    public void run() {
        run(LocalDate.now(PincodeDemandService.INDIA));
    }

    void run(LocalDate today) {
        Map<Receiver, List<String>> done = new LinkedHashMap<>();
        for (PincodePlan plan : plans.findDue(today)) {
            CompanyContext.runAs(plan.getCompanyId(), () -> {
                try {
                    tx.executeWithoutResult(s -> switchOn(plan));
                    done.computeIfAbsent(new Receiver(plan.getCompanyId(), plan.getBranchId()), k -> new ArrayList<>())
                            .add(plan.getPincode());
                } catch (BusinessRuleException refused) {
                    fail(plan, refused.getMessage());
                } catch (RuntimeException e) {
                    log.error("Could not switch on PIN code {} of company {}", plan.getPincode(), plan.getCompanyId(), e);
                    fail(plan, "Something went wrong. Plan it again.");
                }
                return null;
            });
        }
        done.forEach((to, codes) -> CompanyContext.runAs(to.companyId(), () -> {
            log.info("Switched on {} planned PIN code(s) for branch {}", codes.size(), to.branchId());
            notifier.switchedOn(to.companyId(), to.branchId(), codes);
            return null;
        }));
    }

    private void switchOn(PincodePlan due) {
        UUID companyId = due.getCompanyId();
        if (branches.findByIdWithinCompany(due.getBranchId(), companyId).filter(b -> b.isActive() && b.isAllowDelivery()).isEmpty()) {
            throw new BusinessRuleException("The branch no longer delivers.");
        }
        Pincode pincode = CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> {
            Pincode p = pincodes.findByCodeWithinCompany(due.getPincode(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElseThrow(() -> new BusinessRuleException("The PIN code is no longer in Masters."));
            if (!p.isServiceable()) {
                p.setServiceable(true);
                p.setPrepaidAvailable(true);
                p.applyInvariants();
                pincodes.saveAndFlush(p);
            }
            return p;
        });
        UUID holder = mappings.findByCompanyIdAndPincodeId(companyId, pincode.getId()).map(BranchPincodeMapping::getBranchId).orElse(null);
        if (holder == null) {
            BranchPincodeMapping m = new BranchPincodeMapping();
            m.setCompanyId(companyId);
            m.setBranchId(due.getBranchId());
            m.setPincodeId(pincode.getId());
            m.applyInvariants();
            mappings.saveAndFlush(m);
        } else if (!holder.equals(due.getBranchId())) {
            throw new BusinessRuleException("Another branch took this PIN code.");
        }
        PincodePlan plan = plans.findById(due.getId()).orElseThrow();
        plan.setStatus(PincodePlanStatus.DONE);
        plans.saveAndFlush(plan);
        auditService.record(AuditAction.AREA_SERVICE_TURNED_ON, "PincodePlan", plan.getId(),
                Map.of("pincode", due.getPincode(), "branchId", due.getBranchId().toString()));
    }

    private void fail(PincodePlan due, String why) {
        tx.executeWithoutResult(s -> plans.findById(due.getId()).ifPresent(plan -> {
            plan.setStatus(PincodePlanStatus.FAILED);
            plan.setNote(why);
            plans.save(plan);
        }));
    }
}
