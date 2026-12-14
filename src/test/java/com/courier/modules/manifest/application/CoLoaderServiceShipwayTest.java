package com.courier.modules.manifest.application;

import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CoLoaderServiceShipwayTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock
    private CoLoaderRepository repository;

    @InjectMocks
    private CoLoaderService service;

    private CoLoader coLoader;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        coLoader = new CoLoader();
        coLoader.setName("BLUEDART");
        UUID id = UUID.randomUUID();
        when(repository.findWithinCompany(id, COMPANY)).thenReturn(Optional.of(coLoader));
        when(repository.save(any(CoLoader.class))).thenAnswer(i -> i.getArgument(0));
        this.id = id;
    }

    private UUID id;

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void updateStoresShipwayCourier() {
        CoLoader saved = service.update(id, null, null, null, null, null, 3, "Bluedart");

        assertThat(saved.getShipwayCarrierId()).isEqualTo(3);
        assertThat(saved.getShipwayCarrierName()).isEqualTo("Bluedart");
    }

    @Test
    void nullLeavesShipwayCourierAndZeroClearsIt() {
        coLoader.setShipwayCarrierId(3);
        coLoader.setShipwayCarrierName("Bluedart");

        CoLoader kept = service.update(id, null, null, null, null, false, null, null);
        assertThat(kept.getShipwayCarrierId()).isEqualTo(3);
        assertThat(kept.isActive()).isFalse();

        CoLoader cleared = service.update(id, null, null, null, null, null, 0, null);
        assertThat(cleared.getShipwayCarrierId()).isNull();
        assertThat(cleared.getShipwayCarrierName()).isNull();
    }
}
