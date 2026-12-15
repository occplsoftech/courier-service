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
}
