package dev.pramanquant.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void roundsToPaiseOnConstruction() {
        assertThat(Money.of("10.005").amount()).isEqualByComparingTo("10.01");
        assertThat(Money.of("10.004").amount()).isEqualByComparingTo("10.00");
    }

    @Test
    void sumsAreExactWhereDoublesAreNot() {
        Money total = Money.of("0.10").plus(Money.of("0.20"));
        assertThat(total).isEqualTo(Money.of("0.30"));
    }

    @Test
    void multipliesByQuantityAndRate() {
        assertThat(Money.of("500").times(5)).isEqualTo(Money.of("2500"));
        assertThat(Money.of("2500").times(new BigDecimal("0.001"))).isEqualTo(Money.of("2.50"));
    }

    @Test
    void sameValueIsEqualRegardlessOfInputScale() {
        assertThat(Money.of("5")).isEqualTo(Money.of("5.00"));
    }

    @Test
    void detectsLoss() {
        assertThat(Money.of("100").minus(Money.of("160.44")).isNegative()).isTrue();
        assertThat(Money.ZERO.isNegative()).isFalse();
    }

    @Test
    void ordersByAmount() {
        assertThat(Money.of("2")).isLessThan(Money.of("3"));
    }
}
