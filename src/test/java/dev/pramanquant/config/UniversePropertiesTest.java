package dev.pramanquant.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class UniversePropertiesTest {

    @Test
    void refusesMoreRequiredTradingDaysThanTheLookback() {
        assertThatThrownBy(() -> new UniverseProperties(1, 500, 60, 61, BigDecimal.TEN, "INE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min-days-traded");
    }
}
