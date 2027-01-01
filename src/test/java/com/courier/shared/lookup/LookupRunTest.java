package com.courier.shared.lookup;

import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LookupRunTest {

    interface Shared {
        List<String> findByCode(String code);
    }

    interface Cities extends Shared {
        String findOrNull(String code);

        @Modifying
        List<String> findAndChange(String code);

        @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        List<String> findLocked(String code);

        List<String> saveAll(String code);
    }

    interface States extends Shared {
    }

    private final List<String> asked = new ArrayList<>();
    private final Cities cities = remembered(Cities.class);
    private final States states = remembered(States.class);

    @AfterEach
    void clear() {
        CompanyContext.clear();
    }

    @SuppressWarnings("unchecked")
    private <T> T remembered(Class<T> type) {
        ProxyFactory proxy = new ProxyFactory();
        proxy.setInterfaces(type);
        proxy.addAdvice(RememberedLookups.remember(type));
        proxy.addAdvice((org.aopalliance.intercept.MethodInterceptor) call -> {
            asked.add(type.getSimpleName() + "." + call.getMethod().getName() + call.getArguments()[0]);
            return call.getMethod().getReturnType() == String.class ? null
                    : new ArrayList<>(List.of(type.getSimpleName() + call.getArguments()[0]));
        });
        return (T) proxy.getProxy();
    }

    @Test
    @DisplayName("within a run the same lookup is made once; outside one, and in the next run, it is made again")
    void onceARun() {
        cities.findByCode("A");
        cities.findByCode("A");
        assertThat(asked).hasSize(2);
        for (int run = 0; run < 2; run++) {
            asked.clear();
            LookupRun.during(() -> List.of(cities.findByCode("A"), cities.findByCode("A"), cities.findByCode("B")));
            assertThat(asked).containsExactly("Cities.findByCodeA", "Cities.findByCodeB");
        }
    }

    @Test
    @DisplayName("two lists sharing one inherited lookup never answer for each other")
    void perRepository() {
        LookupRun.during(() -> {
            assertThat(cities.findByCode("A")).containsExactly("CitiesA");
            assertThat(states.findByCode("A")).containsExactly("StatesA");
            return null;
        });
    }

    @Test
    @DisplayName("one company never gets another's answer")
    void perCompany() {
        LookupRun.during(() -> {
            CompanyContext.setCompanyId(UUID.randomUUID());
            cities.findByCode("A");
            CompanyContext.setCompanyId(UUID.randomUUID());
            return cities.findByCode("A");
        });
        assertThat(asked).hasSize(2);
    }

    @Test
    @DisplayName("a caller that changes its list does not change the remembered one")
    void copies() {
        LookupRun.during(() -> {
            cities.findByCode("A").clear();
            assertThat(cities.findByCode("A")).containsExactly("CitiesA");
            return null;
        });
    }

    @Test
    @DisplayName("writes, locking reads and empty answers always go through")
    void notRemembered() {
        LookupRun.during(() -> {
            for (int i = 0; i < 2; i++) {
                cities.saveAll("A");
                cities.findAndChange("A");
                cities.findLocked("A");
                cities.findOrNull("A");
            }
            return null;
        });
        assertThat(asked).hasSize(8);
    }

    @Test
    @DisplayName("a run that fails is over: nothing stays behind for the next request on the thread")
    void endsOnFailure() {
        assertThatThrownBy(() -> LookupRun.during(() -> {
            throw new IllegalStateException("no rate");
        })).hasMessage("no rate");
        assertThat(LookupRun.active()).isFalse();
    }
}
