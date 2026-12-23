package com.courier.modules.manifest.application;

import com.courier.modules.manifest.application.command.CreateVehicleCommand;
import com.courier.modules.manifest.application.command.UpdateVehicleCommand;
import com.courier.modules.manifest.domain.Vehicle;
import com.courier.modules.manifest.domain.VehicleRepository;
import com.courier.modules.manifest.domain.VehicleStatus;
import com.courier.modules.manifest.domain.VehicleType;
import com.courier.modules.shipment.application.OpsMenuAccess;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.prepost.PreAuthorize;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VehicleServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock private VehicleRepository repository;
    @Mock private AuditService auditService;

    private VehicleServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new VehicleServiceImpl(repository, auditService);
        CompanyContext.setCompanyId(COMPANY);
        when(repository.save(any(Vehicle.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static CreateVehicleCommand createCommand(String vehicleNumber, VehicleType vehicleType,
                                                        BigDecimal capacityKg) {
        return new CreateVehicleCommand(vehicleNumber, null, vehicleType, null, null, null, null, null, null, null,
                null, capacityKg, null, null, null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("create upper-cases and trims the vehicle number")
    void createNormalisesVehicleNumber() {
        when(repository.existsByCompanyIdAndVehicleNumber(eq(COMPANY), any())).thenReturn(false);

        Vehicle created = service.create(createCommand(" mh12ab1234 ", VehicleType.TRUCK, BigDecimal.TEN));

        assertThat(created.getVehicleNumber()).isEqualTo("MH12AB1234");
        assertThat(created.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
        assertThat(created.isActive()).isTrue();
    }

    @Test
    @DisplayName("create refuses a duplicate vehicle number within the company")
    void createRefusesDuplicateNumber() {
        when(repository.existsByCompanyIdAndVehicleNumber(COMPANY, "MH12AB1234")).thenReturn(true);

        assertThatThrownBy(() -> service.create(createCommand("MH12AB1234", VehicleType.TRUCK, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already in use");
    }

    @Test
    @DisplayName("create refuses a negative capacity")
    void createRefusesNegativeCapacity() {
        assertThatThrownBy(() -> service.create(
                createCommand("MH12AB1234", VehicleType.TRUCK, BigDecimal.valueOf(-1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot be negative");
    }

    @Test
    @DisplayName("deactivate flips active, not the operational status")
    void deactivateFlipsActiveOnly() {
        Vehicle vehicle = Vehicle.builder().vehicleNumber("MH12AB1234").vehicleType(VehicleType.TRUCK)
                .status(VehicleStatus.AVAILABLE).build();
        when(repository.findByIdWithinCompany(any(), eq(COMPANY))).thenReturn(java.util.Optional.of(vehicle));

        Vehicle result = service.deactivate(UUID.randomUUID());

        assertThat(result.isActive()).isFalse();
        assertThat(result.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
    }

    @Test
    @DisplayName("update replaces editable fields and checks the version")
    void updateReplacesFields() {
        UUID id = UUID.randomUUID();
        Vehicle vehicle = Vehicle.builder().vehicleNumber("MH12AB1234").vehicleType(VehicleType.TRUCK)
                .status(VehicleStatus.AVAILABLE).build();
        vehicle.setVersion(0L);
        when(repository.findByIdWithinCompany(id, COMPANY)).thenReturn(java.util.Optional.of(vehicle));
        when(repository.existsByCompanyIdAndVehicleNumber(any(), any())).thenReturn(false);

        UpdateVehicleCommand command = new UpdateVehicleCommand(
                "MH12AB1234", null, VehicleType.VAN, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                VehicleStatus.MAINTENANCE, null, null, 0L);
        Vehicle updated = service.update(id, command);

        assertThat(updated.getVehicleType()).isEqualTo(VehicleType.VAN);
        assertThat(updated.getStatus()).isEqualTo(VehicleStatus.MAINTENANCE);
    }

    private static Vehicle stored(String number) {
        return Vehicle.builder().vehicleNumber(number).vehicleType(VehicleType.TRUCK).build();
    }

    @Test
    @DisplayName("a number typed at dispatch is saved as an active, unverified vehicle")
    void typedNumberIsSavedUnverified() {
        when(repository.findAllByCompanyIdOrderByVehicleNumberAsc(COMPANY)).thenReturn(List.of());

        Vehicle saved = service.findOrCreateUnverified(" mh-12 ab 1234 ");

        assertThat(saved.getVehicleNumber()).isEqualTo("MH12AB1234");
        assertThat(saved.isVerified()).isFalse();
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getVehicleType()).isEqualTo(VehicleType.OTHER);
    }

    @Test
    @DisplayName("a typed number that is already in the fleet reuses that vehicle, however it was spaced")
    void typedNumberReusesExisting() {
        Vehicle existing = stored("MH 12 AB-1234");
        when(repository.findAllByCompanyIdOrderByVehicleNumberAsc(COMPANY)).thenReturn(List.of(existing));

        assertThat(service.findOrCreateUnverified("mh12ab1234")).isSameAs(existing);
        assertThat(existing.isVerified()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("typing the number of a deactivated vehicle is refused, not a way around deactivation")
    void typedNumberOfDeactivatedVehicleIsRefused() {
        Vehicle existing = stored("MH12AB1234");
        existing.deactivate();
        when(repository.findAllByCompanyIdOrderByVehicleNumberAsc(COMPANY)).thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.findOrCreateUnverified("MH12AB1234"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not active");
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "MH12", "ABCDEFGH", "12345678", "MH12AB1234567890"})
    @DisplayName("text that is not a vehicle number is refused")
    void nonVehicleNumberIsRefused(String typed) {
        assertThatThrownBy(() -> service.findOrCreateUnverified(typed))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("valid vehicle number");
    }

    @Test
    @DisplayName("a manager's own vehicle is verified from the start; verify marks a typed one")
    void verifyMarksVehicle() {
        assertThat(service.create(createCommand("MH12AB1234", VehicleType.TRUCK, null)).isVerified()).isTrue();

        Vehicle typed = stored("MH14CD5678");
        typed.setVerified(false);
        when(repository.findByIdWithinCompany(any(), eq(COMPANY))).thenReturn(java.util.Optional.of(typed));
        assertThat(service.verify(UUID.randomUUID()).isVerified()).isTrue();
    }

    @Test
    @DisplayName("dispatch staff may save a typed vehicle; only managers may verify one")
    void accessRules() throws Exception {
        String typed = VehicleServiceImpl.class.getMethod("findOrCreateUnverified", String.class)
                .getAnnotation(PreAuthorize.class).value();
        String verify = VehicleServiceImpl.class.getMethod("verify", UUID.class)
                .getAnnotation(PreAuthorize.class).value();
        assertThat(typed).isEqualTo("hasAuthority('MANIFEST_DISPATCH')" + OpsMenuAccess.DISPATCH);
        assertThat(verify).isEqualTo("hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER')");
    }
}
