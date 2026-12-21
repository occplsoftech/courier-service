package com.courier.modules.company.domain;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** IS020: customer-portal logins (customer_id set) are kept out of the staff user search. */
class UserSpecificationsTest {

    @Test
    @DisplayName("staffOnly matches users without a customer id")
    @SuppressWarnings("unchecked")
    void staffOnlyRequiresNoCustomerId() {
        Root<User> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path<UUID> customerId = mock(Path.class);
        Predicate isNull = mock(Predicate.class);
        when(root.<UUID>get("customerId")).thenReturn(customerId);
        when(cb.isNull(customerId)).thenReturn(isNull);

        Predicate result = UserSpecifications.staffOnly().toPredicate(root, query, cb);

        assertThat(result).isSameAs(isNull);
        verify(cb).isNull(customerId);
    }
}
