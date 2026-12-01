package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.PodOverrideReason;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The shipment response carries the office's POD override (V208), with who made it, or null when none was used. */
class ShipmentPodOverrideMappingTest {

    private final UserLookupPort users = mock(UserLookupPort.class);
    private final ShipmentMapper mapper = new ShipmentMapper(users, mock(SignedLinks.class));

    @Test
    @DisplayName("podOverride has reason, note, who (id and name) and when; null without an override")
    void podOverride() {
        UUID company = UUID.randomUUID();
        UUID office = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-01T06:30:00Z");
        when(users.findUser(office, company)).thenReturn(Optional.of(new UserLookupPort.UserRef(office, "Asha Office")));
        DeliveryAssignment a = DeliveryAssignment.builder().build();
        a.setCompanyId(company);
        a.recordPodOverride(PodOverrideReason.OTHER, "receiver signed paper", office, at);

        var o = mapper.toResponse(new Shipment(), List.of(), a, List.of(), null).podOverride();
        assertThat(o.reason()).isEqualTo("OTHER");
        assertThat(o.note()).isEqualTo("receiver signed paper");
        assertThat(o.byUserId()).isEqualTo(office);
        assertThat(o.byName()).isEqualTo("Asha Office");
        assertThat(o.at()).isEqualTo(at);

        assertThat(mapper.toResponse(new Shipment(), List.of(), DeliveryAssignment.builder().build(), List.of(), null)
                .podOverride()).isNull();
        assertThat(mapper.toResponse(new Shipment(), List.of(), null, List.of(), null).podOverride()).isNull();
    }
}
