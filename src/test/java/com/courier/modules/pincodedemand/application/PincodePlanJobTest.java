package com.courier.modules.pincodedemand.application;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMapping;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.modules.pincodedemand.domain.PincodePlan;
import com.courier.modules.pincodedemand.domain.PincodePlanRepository;
import com.courier.modules.pincodedemand.domain.PincodePlanStatus;
import com.courier.shared.audit.application.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class PincodePlanJobTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);

    private final UUID company = UUID.randomUUID();
    private final UUID branchId = UUID.randomUUID();
    private final PincodePlanRepository plans = mock(PincodePlanRepository.class);
    private final PincodeRepository pincodes = mock(PincodeRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final BranchPincodeMappingRepository mappings = mock(BranchPincodeMappingRepository.class);
    private final PincodePlanNotifier notifier = mock(PincodePlanNotifier.class);
    private final Branch branch = new Branch();
    private PincodePlanJob job;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        job = new PincodePlanJob(plans, pincodes, branches, mappings, notifier, mock(AuditService.class), tx);
        branch.setStatus(BranchStatus.ACTIVE);
        when(branches.findByIdWithinCompany(branchId, company)).thenReturn(Optional.of(branch));
        when(mappings.findByCompanyIdAndPincodeId(any(), any())).thenReturn(Optional.empty());
    }

    private PincodePlan due(String code) {
        PincodePlan p = new PincodePlan();
        p.setId(UUID.randomUUID());
        p.setCompanyId(company);
        p.setPincode(code);
        p.setBranchId(branchId);
        p.setStatus(PincodePlanStatus.PLANNED);
        when(plans.findById(p.getId())).thenReturn(Optional.of(p));
        return p;
    }

    private Pincode off(String code) {
        Pincode p = new Pincode();
        p.setId(UUID.randomUUID());
        p.setCode(code);
        p.setName("Pune");
        p.setAreaId(UUID.randomUUID());
        p.setServiceable(false);
        when(pincodes.findByCodeWithinCompany(code, GlobalMasters.PLATFORM_COMPANY_ID)).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    void switchesOnMapsTheBranchAndTellsItOnce() {
        PincodePlan a = due("411045");
        PincodePlan b = due("411046");
        when(plans.findDue(TODAY)).thenReturn(List.of(a, b));
        Pincode one = off("411045");
        off("411046");

        job.run(TODAY);

        assertThat(one.isServiceable()).isTrue();
        assertThat(a.getStatus()).isEqualTo(PincodePlanStatus.DONE);
        ArgumentCaptor<BranchPincodeMapping> saved = ArgumentCaptor.forClass(BranchPincodeMapping.class);
        verify(mappings, org.mockito.Mockito.times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(m -> assertThat(m.getBranchId()).isEqualTo(branchId));
        verify(notifier).switchedOn(company, branchId, List.of("411045", "411046"));
        verifyNoMoreInteractions(notifier);
    }

    @Test
    void oneThatCannotBeSwitchedOnSaysWhyAndDoesNotStopTheRest() {
        PincodePlan gone = due("499999");
        PincodePlan fine = due("411045");
        when(plans.findDue(TODAY)).thenReturn(List.of(gone, fine));
        when(pincodes.findByCodeWithinCompany("499999", GlobalMasters.PLATFORM_COMPANY_ID)).thenReturn(Optional.empty());
        off("411045");

        job.run(TODAY);

        assertThat(gone.getStatus()).isEqualTo(PincodePlanStatus.FAILED);
        assertThat(gone.getNote()).isEqualTo("The PIN code is no longer in Masters.");
        assertThat(fine.getStatus()).isEqualTo(PincodePlanStatus.DONE);
        verify(notifier).switchedOn(company, branchId, List.of("411045"));
    }

    @Test
    void aBranchThatStoppedDeliveringLeavesThePincodeOff() {
        PincodePlan p = due("411045");
        when(plans.findDue(TODAY)).thenReturn(List.of(p));
        Pincode pin = off("411045");
        branch.setAllowDelivery(false);

        job.run(TODAY);

        assertThat(pin.isServiceable()).isFalse();
        assertThat(p.getStatus()).isEqualTo(PincodePlanStatus.FAILED);
        verify(mappings, never()).saveAndFlush(any());
    }
}
