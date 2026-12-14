package com.courier.modules.company.domain;

/** What a {@link BranchAssignment} assigns to a branch (V265). */
public enum BranchAssignmentMemberType {
    /** A co-loader ({@code co_loaders.id}). */
    CO_LOADER,
    /** A vendor: a Pickup &amp; Delivery Partner branch ({@code branches.id}). */
    VENDOR,
    /** A delivery boy: a user with a rider role ({@code users.id}). */
    DELIVERY_BOY
}
