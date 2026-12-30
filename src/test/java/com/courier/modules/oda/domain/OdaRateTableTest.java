package com.courier.modules.oda.domain;

import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Distance and weight slabs, and how one rate is written. */
class OdaRateTableTest {

    private static final OdaRateTable TABLE = new OdaRateTable(Arrays.asList(50, 100, null), Arrays.asList(20, 50, null), List.of(
            List.of("₹300", "400", "8 / KG MIN 500"), List.of("500", "600", "10/kg"), List.of("1,000", "0", "15.50/kg min 2000"))).checked();

    @ParameterizedTest
    @DisplayName("a value on a slab's end is in that slab, the next is in the one after, and the last has no end")
    @CsvSource({"50,20,300", "51,20,500", "1,21,400", "50,51,500", "50,100,800", "100,60.2,610", "101,20,1000", "697,30,0", "300,1000,15500"})
    void picksSlab(int km, String kg, String amount) {
        assertThat(TABLE.charge(km, new BigDecimal(kg))).isEqualByComparingTo(amount);
    }

    @Test
    @DisplayName("rates are kept in one written form")
    void writtenForm() {
        assertThat(TABLE.rates().get(0)).containsExactly("300", "400", "8/kg min 500");
        assertThat(TABLE.rates().get(2)).containsExactly("1000", "0", "15.5/kg min 2000");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "-5", "300 min 500", "100001", "7/box", "7/kg min"})
    void refusesRate(String rate) {
        assertThatThrownBy(() -> OdaRate.parse(rate)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("what is wrong with a table is named by its slab")
    void refusesTable() {
        assertThatThrownBy(() -> new OdaRateTable(Arrays.asList(50, null), Arrays.asList(20, null), List.of(List.of("1", "2"), List.of("3", "x"))).checked())
                .hasMessageContaining("Above 50 km, Above 20 kg");
        assertThatThrownBy(() -> new OdaRateTable(Arrays.asList(100, 50, null), Arrays.asList(20, null), List.of()).checked()).hasMessageContaining("must rise");
        assertThatThrownBy(() -> new OdaRateTable(List.of(50), Arrays.asList(20, null), List.of()).checked()).hasMessageContaining("Above");
        assertThatThrownBy(() -> new OdaRateTable(Arrays.asList(null, 50, null), Arrays.asList(20, null), List.of()).checked()).hasMessageContaining("Only the last");
        assertThatThrownBy(() -> new OdaRateTable(List.of(), Arrays.asList(20, null), List.of()).checked()).hasMessageContaining("distance slab");
        assertThatThrownBy(() -> new OdaRateTable(Arrays.asList(50, null), Arrays.asList(20, null), List.of(List.of("1", "2"))).checked())
                .hasMessageContaining("every distance slab");
    }
}
