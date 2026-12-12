package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.WeighSource;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Phase 8 of vendor billing: weighing a box, with a photo of the reading when the weight is typed in. */
class ShipmentBoxWeighTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00};
    private static final byte[] PDF = "%PDF-1.4".getBytes();

    private final ShipmentBoxRepository boxes = mock(ShipmentBoxRepository.class);
    private final FileStoragePort storage = mock(FileStoragePort.class);
    private ShipmentBoxService service;
    private ShipmentBox box;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new ShipmentBoxService(boxes, mock(ShipmentRepository.class), mock(ShipmentService.class), storage,
                mock(AuditService.class));
        box = new ShipmentBox();
        box.setId(UUID.randomUUID());
        box.setCompanyId(COMPANY);
        box.setShipmentId(UUID.randomUUID());
        box.setLabel("AWB1-001");
        box.setStatus(ShipmentBoxStatus.ACTIVE);
        when(boxes.findById(box.getId())).thenReturn(Optional.of(box));
        when(boxes.save(any())).thenAnswer(i -> i.getArgument(0));
        when(storage.upload(any())).thenReturn(new FileStoragePort.StoredFile("https://files/w.jpg", "k"));
        var u = new AuthenticatedUser(USER, COMPANY, "ops@test", Set.of(Roles.BRANCH_MANAGER), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void aTypedWeightNeedsAPhotoOfTheReading() {
        assertThatThrownBy(() -> service.weigh(box.getId(), new BigDecimal("12.5"), null, null, null, WeighSource.MANUAL, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("photo of the scale reading");
        assertThatThrownBy(() -> service.weigh(box.getId(), new BigDecimal("12.5"), null, null, null, null, PDF))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("JPEG or PNG");

        ShipmentBox b = service.weigh(box.getId(), new BigDecimal("12.5"), null, null, null, null, JPEG);
        assertThat(b.getActualKg()).isEqualByComparingTo("12.500");
        assertThat(b.getWeighSource()).isEqualTo(WeighSource.MANUAL);
        assertThat(b.getWeighPhotoUrl()).isEqualTo("https://files/w.jpg");
        assertThat(b.getWeighedBy()).isEqualTo(USER);
    }

    @Test
    void aScaleReadingNeedsNoPhotoAndSizesComeAllOrNone() {
        ShipmentBox b = service.weigh(box.getId(), new BigDecimal("3"), new BigDecimal("40"), new BigDecimal("30"),
                new BigDecimal("20"), WeighSource.SCALE, null);
        assertThat(b.getWeighSource()).isEqualTo(WeighSource.SCALE);
        assertThat(b.getWeighPhotoUrl()).isNull();
        assertThat(b.getHeightCm()).isEqualByComparingTo("20");
        verify(storage, never()).upload(any());

        assertThatThrownBy(() -> service.weigh(box.getId(), new BigDecimal("3"), new BigDecimal("40"), null, null, WeighSource.SCALE, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("all three sizes");
        assertThatThrownBy(() -> service.weigh(box.getId(), BigDecimal.ZERO, null, null, null, WeighSource.SCALE, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("above 0");
    }
}
