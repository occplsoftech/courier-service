package com.courier.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

class PreAuthorizeProbeTest {

    static class Dummy {
        @PreAuthorize("hasRole('A') or hasAuthority('X')")
        public void guarded() {}

        @PreAuthorize("isAuthenticated()")
        public void authed() {}

        public void unannotated() {}

        @PreAuthorize("hasRole('A')")
        public void over(int a) {}

        @PreAuthorize("hasRole('B')")
        public void over(String a) {}

        @PreAuthorize("hasRole('A') or (T(com.courier.shared.security.CreatedRoles).onlyCreatedRoles(authentication)"
                + " and hasAuthority('X'))")
        public void createdOnly() {}
    }

    @PreAuthorize("hasRole('C')")
    static class ClassLevel {
        public void inherits() {}
    }

    @Test
    void roleOrAuthority() {
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "guarded", Set.of("A"), Set.of())).isTrue();
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "guarded", Set.of("B"), Set.of("X"))).isTrue();
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "guarded", Set.of("B"), Set.of())).isFalse();
    }

    @Test
    void classLevelFallback() {
        assertThat(PreAuthorizeProbe.allows(ClassLevel.class, "inherits", Set.of("C"), Set.of())).isTrue();
        assertThat(PreAuthorizeProbe.allows(ClassLevel.class, "inherits", Set.of("A"), Set.of())).isFalse();
    }

    @Test
    void isAuthenticated() {
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "authed", Set.of(), Set.of())).isTrue();
    }

    @Test
    void throwsWhenNoAnnotationOrConflictingOverloads() {
        assertThatThrownBy(() -> PreAuthorizeProbe.allows(Dummy.class, "unannotated", Set.of(), Set.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PreAuthorizeProbe.allows(Dummy.class, "over", Set.of("A"), Set.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void evaluatesTypeReferencesAndTheAuthenticationVariable() {
        // T(...) resolves and `authentication` is the probe's principal: a created-only caller with X is let in ...
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "createdOnly", Set.of("JYOTI_ROLE"), Set.of("X"))).isTrue();
        // ... a built-in role holding X is not (the static call really sees its roles) ...
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "createdOnly", Set.of("BOOKING_OPERATOR"), Set.of("X"))).isFalse();
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "createdOnly", Set.of("JYOTI_ROLE", "BOOKING_OPERATOR"),
                Set.of("X"))).isFalse();
        // ... and a created role without X, or no role at all, is refused.
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "createdOnly", Set.of("JYOTI_ROLE"), Set.of())).isFalse();
        assertThat(PreAuthorizeProbe.allows(Dummy.class, "createdOnly", Set.of(), Set.of("X"))).isFalse();
        assertThat(PreAuthorizeProbe.allowsExpression(
                "T(com.courier.shared.security.CreatedRoles).onlyCreatedRoles(authentication)",
                Set.of("JYOTI_ROLE"), Set.of())).isTrue();
    }
}
