package com.courier.modules.finance.api;

import com.courier.modules.finance.api.dto.WalletTransactionResponse;
import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.finance.domain.BranchUserActivityPort;
import com.courier.modules.finance.domain.ReferenceType;
import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.finance.domain.TransactionType;
import com.courier.modules.finance.domain.WalletRepository;
import com.courier.modules.finance.domain.WalletTransaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WalletMapperReceiverTest {

    private final BranchDirectoryPort directory = mock(BranchDirectoryPort.class);
    private final BranchUserActivityPort activity = mock(BranchUserActivityPort.class);
    private final WalletMapper mapper = new WalletMapper(directory, mock(WalletRepository.class), activity);
    private final UUID company = UUID.randomUUID();

    private WalletTransaction entry(ReferenceType type, String ref) {
        WalletTransaction t = WalletTransaction.builder().transactionNo("TXN-" + ref)
                .transactionType(TransactionType.DR).subTransactionType(SubTransactionType.SBK)
                .amount(BigDecimal.TEN).referenceType(type).referenceId(ref).build();
        t.setCompanyId(company);
        return t;
    }

    @Test
    @DisplayName("statement: a shipment entry carries its receiver's name, destination area and city; others none")
    void receiverOnShipmentEntries() {
        when(directory.findUser(any(), any())).thenReturn(Optional.empty());
        when(activity.receiversOf(eq(company), any())).thenReturn(Map.of(
                "OCC1", new BranchUserActivityPort.Receiver("OCC1", "Asha Patil", "Kothrud", "Pune")));
        List<WalletTransaction> page = List.of(entry(ReferenceType.SHIPMENT, "OCC1"),
                entry(ReferenceType.SHIPMENT, "OCC1"), entry(ReferenceType.MANUAL, "M-1"),
                entry(ReferenceType.SHIPMENT, "GONE"));

        List<WalletTransactionResponse> rows = page.stream().map(mapper.withReceivers(page)).toList();

        assertThat(rows.get(0).receiverName()).isEqualTo("Asha Patil");
        assertThat(rows.get(0).receiverArea()).isEqualTo("Kothrud");
        assertThat(rows.get(0).receiverCity()).isEqualTo("Pune");
        assertThat(rows.get(1).receiverName()).isEqualTo("Asha Patil");
        assertThat(rows.get(2).receiverName()).isNull();
        assertThat(rows.get(3).receiverName()).isNull();
        verify(activity, times(1)).receiversOf(eq(company), eq(List.of("OCC1", "GONE")));
    }
}
