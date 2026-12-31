package com.courier.modules.master.domain;

import com.courier.shared.lookup.RememberedInRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * States.
 *
 * <p>{@code countByCompanyIdAndCountryId} is what stops a country being deleted out from
 * under its states. It counts live rows only — {@code @SQLRestriction} hides soft-deleted
 * ones — which is the right reading: a deleted state is not a dependant.
 */
@RememberedInRun
public interface StateRepository extends MasterDataRepository<State> {

    long countByCompanyIdAndCountryId(UUID companyId, UUID countryId);

    List<State> findByCompanyIdAndCountryIdOrderByDisplayOrderAscNameAsc(UUID companyId, UUID countryId);

    /** Used by the postal-lookup auto-resolver, scoped to the parent country. */
    Optional<State> findByCompanyIdAndCountryIdAndNameIgnoreCase(UUID companyId, UUID countryId, String name);
}
