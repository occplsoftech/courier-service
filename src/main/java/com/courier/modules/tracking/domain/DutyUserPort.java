package com.courier.modules.tracking.domain;

import java.util.Optional;
import java.util.UUID;

/** What duty tracking needs to know about a user. This module owns the interface; {@code modules/company} supplies the adapter. */
public interface DutyUserPort {

    /** The branch this user is placed at ({@code users.branch_id}), if any. */
    Optional<UUID> branchOfUser(UUID userId, UUID companyId);
}
