package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalHandler;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A rate card goes live when approved, and returns to draft when rejected or withdrawn. */
@Component
@RequiredArgsConstructor
public class RateCardApproval implements ApprovalHandler {

    private final RateCardService service;

    @Override
    public ApprovalSubjectType type() {
        return ApprovalSubjectType.RATE_CARD;
    }

    @Override
    public void onApproved(ApprovalRequest request) {
        service.approved(request);
    }

    @Override
    public void onClosedWithoutApproval(ApprovalRequest request) {
        service.returned(request);
    }
}
