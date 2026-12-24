package com.courier.modules.customer.application;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerAddress;
import com.courier.modules.customer.domain.CustomerAddressRepository;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

/**
 * Read access to one business customer for the customer portal ({@code customerportal}).
 *
 * <p>No {@code @PreAuthorize} here on purpose: the portal has already resolved the customer
 * from the signed-in account ({@code users.customer_id}) and is the only caller. Never expose
 * this through a controller of its own — {@link CustomerService}'s gates are for staff, and a
 * {@code CUSTOMER} token is kept away from them by the scope gate.
 */
@Service
@RequiredArgsConstructor
public class CustomerPortalLookup {

    private final CustomerRepository customerRepository;
    private final CustomerAddressRepository addressRepository;

    /** The customer when it is an ACTIVE business customer of that company. */
    @Transactional(readOnly = true)
    public Optional<Customer> findActiveBusinessCustomer(UUID companyId, UUID customerId) {
        return customerRepository.findByIdWithinCompany(customerId, companyId)
                .filter(c -> c.getCustomerType() == CustomerType.BUSINESS)
                .filter(Customer::isActive);
    }

    /** Every ACTIVE business customer of that company, by name. */
    @Transactional(readOnly = true)
    public List<Customer> activeBusinessCustomers(UUID companyId) {
        return customerRepository.findActiveBusinessCustomers(companyId).stream()
                .sorted(java.util.Comparator.comparing(Customer::displayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Customer::getCustomerCode))
                .toList();
    }

    /**
     * The customers below this one: the customers it registered, the ones they registered, and so on, active or not (a
     * deactivated sub-customer's old shipments stay visible to its parent). Never the customer itself, its parent or its
     * siblings. Walks at most {@value #MAX_DEPTH} levels and stops adding past {@value #MAX_DESCENDANTS} ids; a cycle in
     * {@code parent_customer_id} cannot loop.
     */
    @Transactional(readOnly = true)
    public Set<UUID> descendantIds(UUID companyId, UUID customerId) {
        Set<UUID> found = new LinkedHashSet<>();
        Set<UUID> level = Set.of(customerId);
        for (int depth = 0; depth < MAX_DEPTH && !level.isEmpty() && found.size() < MAX_DESCENDANTS; depth++) {
            Set<UUID> next = new LinkedHashSet<>();
            for (UUID id : customerRepository.findChildIds(companyId, level)) {
                if (!id.equals(customerId) && found.size() < MAX_DESCENDANTS && found.add(id)) {
                    next.add(id);
                }
            }
            level = next;
        }
        return found;
    }

    static final int MAX_DEPTH = 10;
    static final int MAX_DESCENDANTS = 5000;

    /** How many active business customers have this home branch (13.2). */
    @Transactional(readOnly = true)
    public long countBusinessCustomersOfBranch(UUID companyId, UUID branchId) {
        return customerRepository.countBusinessCustomersOfBranch(companyId, branchId);
    }

    /** Whether the customer is priced from their own rate card (true) or the company's rates (false, also when unknown). */
    @Transactional(readOnly = true)
    public boolean usesBusinessRates(UUID companyId, UUID customerId) {
        return customerRepository.findByIdWithinCompany(customerId, companyId)
                .map(Customer::isUseBusinessRates).orElse(false);
    }

    /** Code and display name of each of these customers of the company (missing ids are left out). */
    @Transactional(readOnly = true)
    public Map<UUID, Customer> byIds(UUID companyId, java.util.Collection<UUID> ids) {
        Map<UUID, Customer> out = new java.util.HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        customerRepository.findAllById(ids).stream()
                .filter(c -> companyId.equals(c.getCompanyId()))
                .forEach(c -> out.put(c.getId(), c));
        return out;
    }

    /** The customer's ACTIVE addresses, oldest first. */
    @Transactional(readOnly = true)
    public List<CustomerAddress> activeAddresses(UUID companyId, UUID customerId) {
        return addressRepository.findAllByCustomerIdWithinCompany(customerId, companyId).stream()
                .filter(CustomerAddress::isActive)
                .toList();
    }
}
