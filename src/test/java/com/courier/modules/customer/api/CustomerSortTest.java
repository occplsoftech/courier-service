package com.courier.modules.customer.api;

import com.courier.modules.customer.application.CustomerLogoService;
import com.courier.modules.customer.application.CustomerService;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** ?sort= on the customer list: the name sort and the allowed keys. */
class CustomerSortTest {

    private final CustomerController controller = new CustomerController(mock(CustomerService.class), mock(CustomerLogoService.class),
            mock(com.courier.modules.customer.application.CustomerAddressService.class), mock(CustomerMapper.class));

    private Sort sanitise(Sort sort) throws Exception {
        Method m = CustomerController.class.getDeclaredMethod("sanitise", Pageable.class);
        m.setAccessible(true);
        try {
            return ((Pageable) m.invoke(controller, PageRequest.of(0, 20, sort))).getSort();
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    @Test
    void displayNameSortsByCompanyNameThenPersonNameIgnoringCase() throws Exception {
        Sort s = sanitise(Sort.by(Sort.Order.asc("displayName")));
        assertThat(s.stream().map(Sort.Order::getProperty)).containsExactly("companyName", "firstName", "lastName");
        assertThat(s.stream().allMatch(Sort.Order::isIgnoreCase)).isTrue();
        assertThat(sanitise(Sort.by(Sort.Order.desc("name"))).getOrderFor("companyName").getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void otherKeysUnchangedAndNotCaseInsensitive() throws Exception {
        Sort s = sanitise(Sort.by(Sort.Order.asc("createdDate")));
        assertThat(s.getOrderFor("createdAt")).isNotNull();
        assertThat(s.getOrderFor("createdAt").isIgnoreCase()).isFalse();
        assertThat(sanitise(Sort.unsorted()).getOrderFor("customerCode")).isNotNull();
    }

    @Test
    void unknownKeyRefused() {
        assertThatThrownBy(() -> sanitise(Sort.by("passwordHash"))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("displayName");
    }
}
