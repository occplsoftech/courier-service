package com.courier.modules.customer.domain;

import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.lookup.RememberedInRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Customers, within a company.
 *
 * <p>Company-owned: every derived query relies on {@code CompanyContext} being bound.
 * Single-row loads go through {@link #findByIdWithinCompany} — a primary-key load
 * bypasses the Hibernate filter. Uniqueness checks are native and (for the code)
 * count soft-deleted rows, the same reasoning {@code BranchRepository} documents.
 */
@RememberedInRun
public interface CustomerRepository extends JpaRepository<Customer, UUID>,
        JpaSpecificationExecutor<Customer> {

    @Query("select c from Customer c where c.id = :id and c.companyId = :companyId")
    Optional<Customer> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /**
     * Sets or clears the brand logo without touching the row's version, so saving a logo never makes an open edit form of
     * the same customer stale. Returns 0 when the customer is not in the company.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Customer c set c.logoDataUrl = :logo where c.id = :id and c.companyId = :companyId")
    int setLogo(@Param("id") UUID id, @Param("companyId") UUID companyId, @Param("logo") String logo);

    /** Ids of the customers any of these customers registered (one level down), within the company. */
    @Query("select c.id from Customer c where c.companyId = :companyId and c.parentCustomerId in :parentIds")
    java.util.List<UUID> findChildIds(@Param("companyId") UUID companyId, @Param("parentIds") java.util.Collection<UUID> parentIds);

    /** The customers a customer registered, newest first. */
    @Query("select c from Customer c where c.companyId = :companyId and c.parentCustomerId = :parentId order by c.createdAt desc")
    java.util.List<Customer> findChildren(@Param("companyId") UUID companyId, @Param("parentId") UUID parentId);

    /** Exact match, not the {@code search} LIKE — used to find-or-create a customer by the
     *  number typed at booking, so a repeat customer is reused rather than duplicated. */
    @Query("select c from Customer c where c.companyId = :companyId and c.mobile = :mobile order by c.createdAt asc")
    java.util.List<Customer> findAllByCompanyIdAndMobile(@Param("companyId") UUID companyId, @Param("mobile") String mobile);

    /** The customer with this number: none for the shared placeholder 9999999999 (it means "no number", many business
     *  customers carry it), and the oldest when an older number is on more than one customer. */
    default Optional<Customer> findByCompanyIdAndMobile(UUID companyId, String mobile) {
        if (mobile == null || Customer.isPlaceholderMobile(mobile)) {
            return Optional.empty();
        }
        return findAllByCompanyIdAndMobile(companyId, mobile).stream().findFirst();
    }

    long countByCompanyId(UUID companyId);

    default boolean isCodeTaken(UUID companyId, String customerCode, UUID excludeId) {
        return countByCodeIncludingDeleted(TimeOrderedUuid.toBytes(companyId), customerCode,
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    /**
     * Mobile is unique within the company but, unlike the code, is <b>not</b> reserved
     * past a soft delete — see {@link Customer}'s class comment.
     */
    default boolean isMobileTaken(UUID companyId, String mobile, UUID excludeId) {
        return countByMobile(TimeOrderedUuid.toBytes(companyId), mobile,
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    /**
     * The highest number in the company's {@code OCCPL0001} series, deleted customers and codes typed or imported
     * included; 0 when there is none. Call inside the transaction that saves the customer: the company row stays
     * locked until it ends, so two customers created together never get the same number.
     */
    default long lockAndFindLastSeriesNumber(UUID companyId) {
        byte[] id = TimeOrderedUuid.toBytes(companyId);
        lockCompanyForCode(id);
        return lastSeriesNumber(id);
    }

    @Query(value = "SELECT 1 FROM companies WHERE company_id = :companyId FOR UPDATE", nativeQuery = true)
    java.util.List<Integer> lockCompanyForCode(@Param("companyId") byte[] companyId);

    /** FOR SHARE reads the latest committed rows, not the snapshot taken before the lock was granted. At most six
     *  digits, so a phone number typed after the prefix does not become the last number. */
    @Query(value = """
            SELECT COALESCE(MAX(CAST(SUBSTRING(customer_code, 6) AS UNSIGNED)), 0) FROM customers
            WHERE company_id = :companyId AND customer_code LIKE 'OCCPL%'
              AND customer_code REGEXP '^OCCPL[0-9]{1,6}$'
            FOR SHARE
            """, nativeQuery = true)
    long lastSeriesNumber(@Param("companyId") byte[] companyId);

    @Query(value = """
            SELECT COUNT(*) FROM customers
            WHERE company_id = :companyId AND customer_code = :customerCode
              AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByCodeIncludingDeleted(@Param("companyId") byte[] companyId,
                                     @Param("customerCode") String customerCode,
                                     @Param("excludeId") byte[] excludeId);

    @Query(value = """
            SELECT COUNT(*) FROM customers
            WHERE company_id = :companyId AND mobile = :mobile AND deleted = FALSE
              AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByMobile(@Param("companyId") byte[] companyId,
                       @Param("mobile") String mobile,
                       @Param("excludeId") byte[] excludeId);

    /** The company's active business customers. */
    @Query("select c from Customer c where c.companyId = :companyId "
            + "and c.customerType = com.courier.modules.customer.domain.CustomerType.BUSINESS "
            + "and c.status = com.courier.modules.customer.domain.CustomerStatus.ACTIVE")
    java.util.List<Customer> findActiveBusinessCustomers(@Param("companyId") UUID companyId);

    /** Active business customers whose home branch this is (13.2). */
    @org.springframework.data.jpa.repository.Query("select count(c) from Customer c where c.companyId = :companyId and c.homeBranchId = :branchId "
            + "and c.customerType = com.courier.modules.customer.domain.CustomerType.BUSINESS "
            + "and c.status = com.courier.modules.customer.domain.CustomerStatus.ACTIVE")
    long countBusinessCustomersOfBranch(@org.springframework.data.repository.query.Param("companyId") UUID companyId,
                                        @org.springframework.data.repository.query.Param("branchId") UUID branchId);
}
