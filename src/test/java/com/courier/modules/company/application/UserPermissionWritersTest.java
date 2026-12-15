package com.courier.modules.company.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.testsupport.PreAuthorizeProbe;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UserPermissionWritersTest {

    private static boolean canWrite(String role) {
        return PreAuthorizeProbe.allows(UserPermissionServiceImpl.class, "updateUserPermissions", Set.of(role), Set.of());
    }

    private static boolean canRead(String role) {
        return PreAuthorizeProbe.allows(UserPermissionServiceImpl.class, "getMenuPermissions", Set.of(role), Set.of());
    }

    @Test
    @DisplayName("only a company admin may change a user's permission ticks")
    void onlyCompanyAdminWrites() {
        assertThat(canWrite("COMPANY_ADMIN")).isTrue();
        assertThat(canWrite("BRANCH_MANAGER")).isFalse();
        assertThat(canWrite("SUPER_ADMIN")).isFalse();
    }

    @Test
    @DisplayName("a branch manager may still read the page")
    void branchManagerStillReads() {
        assertThat(canRead("BRANCH_MANAGER")).isTrue();
        assertThat(canRead("COMPANY_ADMIN")).isTrue();
    }
}
