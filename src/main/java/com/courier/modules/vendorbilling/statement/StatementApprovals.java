package com.courier.modules.vendorbilling.statement;

import com.courier.modules.approval.application.ApprovalHandler;
import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * Approval outcomes for statements and notes. The services are injected lazily: they raise approvals themselves, so
 * ApprovalService → handler → service → ApprovalService would be a cycle and the application would not start.
 */
final class StatementApprovals {

    private StatementApprovals() {
    }

    /** An approved statement becomes payable; rejected or withdrawn, it goes back for correction. */
    @Component
    static class ForStatement implements ApprovalHandler {
        private final StatementService service;

        ForStatement(@Lazy StatementService service) {
            this.service = service;
        }

        @Override
        public ApprovalSubjectType type() {
            return ApprovalSubjectType.STATEMENT;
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

    /** An approved note is billed on the partner's next statement; a rejected one never is. */
    @Component
    static class ForNote implements ApprovalHandler {
        private final AdjustmentNoteService service;

        ForNote(@Lazy AdjustmentNoteService service) {
            this.service = service;
        }

        @Override
        public ApprovalSubjectType type() {
            return ApprovalSubjectType.ADJUSTMENT_NOTE;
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
}
