package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.ShipmentFieldChange;
import com.courier.modules.shipment.domain.ShipmentFieldChangeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ShipmentChangeLogTest {

    @Test
    @DisplayName("one row per changed field, old and new value, same change set; unchanged and blank-vs-null skipped")
    @SuppressWarnings("unchecked")
    void recordsChangedFieldsOnly() {
        ShipmentFieldChangeRepository repo = mock(ShipmentFieldChangeRepository.class);
        ShipmentChangeLog log = new ShipmentChangeLog(repo);
        UUID company = UUID.randomUUID(), shipment = UUID.randomUUID();
        Map<String, String> before = new LinkedHashMap<>();
        before.put("Receiver", "Ravi");
        before.put("Booking date", "2026-12-03");
        before.put("Remarks", null);
        before.put("Total amount", "355");
        Map<String, String> after = new LinkedHashMap<>(before);
        after.put("Receiver", "Ravi Kumar");
        after.put("Remarks", "  ");
        after.put("Total amount", "400");

        assertThat(log.record(company, shipment, before, after, ShipmentFieldChange.EDIT)).isEqualTo(2);

        ArgumentCaptor<List<ShipmentFieldChange>> saved = ArgumentCaptor.forClass(List.class);
        verify(repo).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(ShipmentFieldChange::getFieldName, ShipmentFieldChange::getOldValue,
                ShipmentFieldChange::getNewValue).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Receiver", "Ravi", "Ravi Kumar"),
                org.assertj.core.groups.Tuple.tuple("Total amount", "355", "400"));
        assertThat(saved.getValue()).allSatisfy(r -> {
            assertThat(r.getCompanyId()).isEqualTo(company);
            assertThat(r.getShipmentId()).isEqualTo(shipment);
            assertThat(r.getSource()).isEqualTo("EDIT");
        });
        assertThat(saved.getValue().get(0).getChangeSet()).isEqualTo(saved.getValue().get(1).getChangeSet());
    }
}
