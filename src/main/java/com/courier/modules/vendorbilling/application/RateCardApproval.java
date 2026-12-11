package com.courier.modules.vendorbilling.application;

import com.courier.modules.approval.application.ApprovalHandler;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * A rate card goes live when approved, and returns to draft when rejected or withdrawn. The service is injected lazily:
 * it raises approvals itself, so ApprovalService → this handler → RateCardService → ApprovalService would be a cycle
 * and the application would not start.
 */
@Component
public class RateCardApproval implements ApprovalHandler {

    private final RateCardService service;

    public RateCardApproval(@Lazy RateCardService service) {
        this.service = service;
    }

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
