package com.courier.modules.approval.application;

import com.courier.modules.approval.domain.ApprovalRequest;
import com.courier.modules.approval.domain.ApprovalSubjectType;

/**
 * Acts on the outcome of one subject type's requests, inside the deciding transaction: a failure rolls the decision
 * back too. One bean per {@link ApprovalSubjectType}.
 */
public interface ApprovalHandler {

    ApprovalSubjectType type();

    /** The last step approved: make the change take effect. */
    void onApproved(ApprovalRequest request);

    /** Rejected at any step, or cancelled by its maker: undo whatever waits on it. */
    void onClosedWithoutApproval(ApprovalRequest request);
}
