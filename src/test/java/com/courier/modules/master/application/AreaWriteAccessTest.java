package com.courier.modules.master.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.shared.security.Roles;
import com.courier.testsupport.PreAuthorizeProbe;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Who may write the Area master: a company admin may add an area (to add a pincode for it), not edit or delete one. */
class AreaWriteAccessTest {

    private static boolean allows(String method, String role) {
        return PreAuthorizeProbe.allows(AreaServiceImpl.class, method, Set.of(role), Set.of());
    }

    @Test
    void companyAdminAndSuperAdminMayCreateAnArea() {
        assertThat(allows("create", Roles.COMPANY_ADMIN)).isTrue();
        assertThat(allows("create", Roles.SUPER_ADMIN)).isTrue();
    }

    @Test
    void otherCompanyRolesMayNotCreateAnArea() {
        assertThat(allows("create", Roles.BRANCH_MANAGER)).isFalse();
    }

    @Test
    void companyAdminMayCorrectTheNameAndNobodyBelow() {
        assertThat(allows("rename", Roles.COMPANY_ADMIN)).isTrue();
        assertThat(allows("rename", Roles.SUPER_ADMIN)).isTrue();
        assertThat(allows("rename", Roles.BRANCH_MANAGER)).isFalse();
    }

    @Test
    void editingAndDeletingStayWithTheSuperAdmin() {
        assertThat(allows("update", Roles.COMPANY_ADMIN)).isFalse();
        assertThat(allows("delete", Roles.COMPANY_ADMIN)).isFalse();
        assertThat(allows("update", Roles.SUPER_ADMIN)).isTrue();
    }
}
