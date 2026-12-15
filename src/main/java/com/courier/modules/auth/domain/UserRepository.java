package com.courier.modules.auth.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Users, always within the bound company.
 *
 * <p>Every method here relies on the Hibernate {@code companyFilter} being active,
 * which {@code CompanyFilterAspect} guarantees whenever {@code CompanyContext} is set.
 * Callers must bind the company <em>before</em> invoking anything on this interface;
 * the login use case does so from the validated {@code companyId}.
 *
 * <p>Note the absence of {@code findById}: for a company-owned entity Hibernate does
 * not apply filters to a primary-key load, so {@code findById} would happily return
 * another company's row. {@link #findByIdWithinCompany} makes the company predicate
 * explicit instead.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /**
     * The sign-in lookup used by the platform: the company predicate is part of the query, so the result can never
     * be another company's account even when two companies share an email address (the same person administers
     * several of them). It does not depend on the Hibernate filter.
     */
    /** The customer-portal account of one business customer, if any (V128 {@code customer_id}). */
    @Query("select u from User u where u.customerId = :customerId and u.companyId = :companyId")
    Optional<User> findByCustomerIdWithinCompany(@Param("customerId") UUID customerId,
                                                 @Param("companyId") UUID companyId);

    @Query("select u from User u where u.email = :email and u.companyId = :companyId")
    Optional<User> findByEmailWithinCompany(@Param("email") String email, @Param("companyId") UUID companyId);

    /**
     * Mobile-number login (direct request: "user able to login using there contact
     * number as well") — same company-scoping requirement as {@link #findByEmail},
     * the caller must bind {@code CompanyContext} first. {@code mobile} carries no
     * uniqueness constraint at the DB level (unlike {@code email}), so this is
     * {@code findFirst}, oldest account first, rather than a plain {@code findBy}
     * that would throw on a duplicate — acceptable here since {@code
     * company.UserServiceImpl} is expected to keep it de facto unique per company,
     * same trust level {@code company.User.mobile} itself already operates under.
     */
    Optional<User> findFirstByMobileOrderByCreatedAtAsc(String mobile);

    /**
     * Mobile-number login by digits: the company's active users whose {@code mobile} or {@code phone} ends in
     * {@code last10} once every non-digit is stripped, so "+91 98765 43210" and "098765-43210" both match
     * {@code 9876543210}. Branch managers and admins are provisioned with their number in {@code phone}, only the
     * user form fills {@code mobile}: {@code phone} counts only while {@code mobile} is empty, so a mobile changed on
     * Edit User is the sign-in number and the old one stops working. Oldest first; the caller decides what several matches mean.
     * The company is an explicit predicate, independent of the Hibernate filter.
     */
    default List<User> findActiveByMobileDigits(UUID companyId, String last10) {
        return findActiveIdsByMobileDigits(com.courier.shared.domain.TimeOrderedUuid.toBytes(companyId), last10).stream()
                .map(com.courier.shared.domain.TimeOrderedUuid::fromBytes)
                .map(this::findById).flatMap(java.util.Optional::stream).toList();
    }

    @Query(value = """
            SELECT u.id FROM users u
            WHERE u.company_id = :companyId AND u.deleted = 0 AND u.status = 'ACTIVE'
              AND (RIGHT(REGEXP_REPLACE(u.mobile, '[^0-9]', ''), 10) = :last10
                   OR (COALESCE(TRIM(u.mobile), '') = ''
                       AND RIGHT(REGEXP_REPLACE(u.phone, '[^0-9]', ''), 10) = :last10))
            ORDER BY u.created_at ASC
            """, nativeQuery = true)
    List<byte[]> findActiveIdsByMobileDigits(@Param("companyId") byte[] companyId, @Param("last10") String last10);

    /** Sign-in by username: the email of the user with that username (stored lowercased; unique across the platform).
     *  Native: this module's User mapping has no username field. */
    @Query(value = "SELECT email FROM users WHERE username = :username AND deleted = 0 LIMIT 1", nativeQuery = true)
    Optional<String> findEmailByUsername(@Param("username") String username);

    /**
     * Explicit company predicate rather than {@code findById}, because a PK load
     * bypasses the Hibernate filter. Belt and braces: the filter also applies, so
     * the company is checked twice.
     */
    @Query("select u from User u where u.id = :id and u.companyId = :companyId")
    Optional<User> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /**
     * Bulk lock clear, used when a password reset unlocks an account. Written as a
     * modifying query so it cannot be defeated by a stale in-memory copy.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.failedAttempts = 0, u.lockedUntil = null where u.id = :id")
    void clearLock(@Param("id") UUID id);

    /**
     * Cross-company lookup for platform-level sign-in (SUPER_ADMIN / PLATFORM_ADMIN),
     * which is not scoped to any one company and therefore carries no company slug.
     *
     * <p><b>Deliberately crosses companies.</b> The Hibernate {@code companyFilter} is
     * inactive here because it must be invoked with <em>no company bound</em> — the
     * whole point is to discover the platform admin's home company. It is safe only
     * because the {@code role in :roles} predicate restricts the result to accounts
     * that are already company-unbound platform operators; a normal company user's
     * email never matches, so this cannot be used to enumerate ordinary accounts.
     * Callers must still verify the password through the normal flow.
     */
    @Query("select distinct u from User u join u.roles r where u.email = :email and r in :roles")
    List<User> findPlatformUsersByEmail(@Param("email") String email,
                                        @Param("roles") Collection<Role> roles);

    /**
     * Every account holding one of the platform-tier roles, across all companies.
     *
     * <p><b>Deliberately crosses companies</b>, for the same reason as the lookup above
     * and with the same safeguard: the {@code r in :roles} predicate confines the result
     * to accounts that are company-unbound by definition. It exists so a super admin can
     * see who else holds their own level of access — the one list nobody else may read,
     * which is why the calling service requires {@code SUPER_ADMIN}.
     */
    @Query("select distinct u from User u join u.roles r where r in :roles order by u.email asc")
    List<User> findAllByRoleIn(@Param("roles") Collection<Role> roles);

    /** Whether an address is taken anywhere on the platform, not merely in one company. */
    @Query("select count(u) > 0 from User u where u.email = :email")
    boolean existsByEmailAcrossCompanies(@Param("email") String email);

    /**
     * A company's own users holding {@code role}, oldest first — used only by SUPER_ADMIN
     * impersonation, which needs a real user to act as rather than minting a token for
     * nobody. Every company is provisioned with exactly one {@code COMPANY_ADMIN}
     * ({@code UserProvisioningServiceImpl#provisionAdmin}), but this tolerates zero (an
     * admin later deactivated) or more than one without failing — the caller decides.
     *
     * <p>Callers must bind {@code CompanyContext} to {@code companyId} first, same as
     * every other method here — the explicit predicate is belt and braces, not a
     * substitute for the Hibernate filter.
     */
    @Query("select u from User u join u.roles r where u.companyId = :companyId and r = :role "
            + "and u.status = :status order by u.createdAt asc")
    List<User> findByCompanyIdAndRoleAndStatus(@Param("companyId") UUID companyId,
                                               @Param("role") Role role,
                                               @Param("status") UserStatus status);

    /**
     * A branch's own users holding {@code role}, oldest first — used only by COMPANY_ADMIN
     * "login as branch" impersonation, the same shape as {@link #findByCompanyIdAndRoleAndStatus}
     * with an extra branch predicate. Tolerates zero (no manager assigned yet) or more than one
     * without failing — the caller decides.
     *
     * <p>Callers must bind {@code CompanyContext} to {@code companyId} first, same as every
     * other method here.
     */
    default List<User> findByCompanyIdAndBranchIdAndRoleAndStatus(UUID companyId, UUID branchId, Role role, UserStatus status) {
        return findBranchUserIdsWithRole(com.courier.shared.domain.TimeOrderedUuid.toBytes(companyId),
                        com.courier.shared.domain.TimeOrderedUuid.toBytes(branchId), role.name(), status.name()).stream()
                .map(com.courier.shared.domain.TimeOrderedUuid::fromBytes)
                .map(this::findById).flatMap(java.util.Optional::stream).toList();
    }

    /**
     * Ids of a branch's users holding {@code role}, oldest first, through either grant: the legacy JWT role
     * ({@code user_roles}) or a company-role grant ({@code user_company_roles}, what the Users screen and the user
     * import assign). A user placed at the branch or set as its manager ({@code branches.manager_id}).
     */
    @Query(value = """
            SELECT u.id FROM users u
            WHERE u.company_id = :companyId AND u.deleted = FALSE AND u.status = :status
              AND (u.branch_id = :branchId
                   OR u.id IN (SELECT b.manager_id FROM branches b WHERE b.id = :branchId AND b.deleted = FALSE))
              AND (EXISTS (SELECT 1 FROM user_roles ur WHERE ur.user_id = u.id AND ur.role = :role)
                   OR EXISTS (SELECT 1 FROM user_company_roles r
                              WHERE r.user_id = u.id AND r.deleted = FALSE AND r.role_code = :role))
            ORDER BY u.created_at ASC
            """, nativeQuery = true)
    List<byte[]> findBranchUserIdsWithRole(@Param("companyId") byte[] companyId, @Param("branchId") byte[] branchId,
                                           @Param("role") String role, @Param("status") String status);
}
