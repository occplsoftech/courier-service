package com.courier.modules.master.domain;

import com.courier.shared.lookup.RememberedInRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Districts, within a state. */
@RememberedInRun
public interface DistrictRepository extends MasterDataRepository<District> {

    long countByCompanyIdAndStateId(UUID companyId, UUID stateId);

    List<District> findByCompanyIdAndStateIdOrderByDisplayOrderAscNameAsc(UUID companyId, UUID stateId);

    /** Used by the postal-lookup auto-resolver, scoped to the parent state. */
    Optional<District> findByCompanyIdAndStateIdAndNameIgnoreCase(UUID companyId, UUID stateId, String name);

    /** Used by District Level Freight's Excel import to resolve a "District" cell by name
     *  alone (the sheet does not name a state), scoped to the global geography owner. */
    Optional<District> findByCompanyIdAndNameIgnoreCase(UUID companyId, String name);
}
