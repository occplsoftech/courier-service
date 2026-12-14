package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayUserCourier;
import com.courier.modules.forwarding.shipway.domain.ShipwayUserCourierRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipwayUserCourierServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final ShipwayUserCourierRepository repository = mock(ShipwayUserCourierRepository.class);
    private final ShipwayUserCourierService service = new ShipwayUserCourierService(repository);

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(repository.save(any(ShipwayUserCourier.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void clear() {
        CompanyContext.clear();
    }

    @Test
    void setsANewCourierForAUser() {
        when(repository.findByUserWithinCompany(USER, COMPANY)).thenReturn(Optional.empty());

        ShipwayUserCourier m = service.set(USER, 3, " Bluedart ");

        assertThat(m.getUserId()).isEqualTo(USER);
        assertThat(m.getCarrierId()).isEqualTo(3);
        assertThat(m.getCarrierName()).isEqualTo("Bluedart");
    }

    @Test
    void changesTheCourierOfAMappedUser() {
        ShipwayUserCourier existing = new ShipwayUserCourier();
        existing.setUserId(USER);
        existing.setCarrierId(3);
        existing.setCarrierName("Bluedart");
        when(repository.findByUserWithinCompany(USER, COMPANY)).thenReturn(Optional.of(existing));

        ShipwayUserCourier m = service.set(USER, 7, "Delhivery");

        assertThat(m).isSameAs(existing);
        assertThat(m.getCarrierId()).isEqualTo(7);
    }

    @Test
    void refusesAMissingCourier() {
        assertThatThrownBy(() -> service.set(USER, 0, "x")).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Choose the user's Shipway courier.");
    }

    @Test
    void removesTheMapping() {
        service.remove(USER);

        verify(repository).deleteByUserWithinCompany(USER, COMPANY);
    }

    @Test
    void listsTheCompanysMappings() {
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(new ShipwayUserCourier()));

        assertThat(service.list()).hasSize(1);
    }
}
