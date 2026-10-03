package dev.pramanquant.plan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TradePlannerTest {

    static final PlanProperties PLANS = new PlanProperties(1, 14,
            new PlanProperties.Rules(new BigDecimal("0.25"), 10, new BigDecimal("0.75"), new BigDecimal("2"),
                    new BigDecimal("2"), 10),
            new PlanProperties.Rules(new BigDecimal("0.5"), 60, new BigDecimal("2"), new BigDecimal("4"),
                    new BigDecimal("3"), 126));

    /** 15 days of open 100, high 102, low 98, close 100, except an optional deeper low on day 10. */
    static History history(int deepLowPaise) {
        List<LocalDate> days = new ArrayList<>();
        SymbolSeries.Builder b = SymbolSeries.builder("ABC", 15);
        for (int i = 0; i < 15; i++) {
            days.add(LocalDate.of(2026, 2, 2).plusDays(i));
            b.bar(i, 10000, 10200, i == 10 ? deepLowPaise : 9800, 10000, 1000, 100_000, 1.0);
        }
        MarketData data = new MarketData(new TradingCalendar(days), Map.of("ABC", b.build()), Map.of(0, Set.of("ABC")),
                List.of(), List.of(), List.of(), List.of());
        return data.viewAt(14).history("ABC").orElseThrow();
    }

    final TradePlanner planner = new TradePlanner(PLANS);

    @Test
    void aSwingLowCloserThanTheMinimumIsPushedOutToMinimumAtrDistance() {
        // ATR = 4. The 10-day low is 98, so the stop would be 97.95, 2.05 away; the minimum is 0.75 x 4 = 3.
        TradePlan p = planner.plan(history(9800), Horizon.SWING, "test", null).plan();
        assertThat(p.stop()).isEqualTo(Money.of("97.00"));
        assertThat(p.target()).isEqualTo(Money.of("106.00"));    // 100 + 2 x 3
        assertThat(p.entryLow()).isEqualTo(Money.of("99.00"));   // 100 - 0.25 x 4
        assertThat(p.entryHigh()).isEqualTo(Money.of("101.00"));
        assertThat(p.maxHoldingDays()).isEqualTo(10);
        assertThat(p.signalDate()).isEqualTo(LocalDate.of(2026, 2, 16));
    }

    @Test
    void aSwingLowFartherThanTheMaximumIsPulledInToMaximumAtrDistance() {
        // A low of 90 on day 10 makes that day's true range 12, so ATR = (13 x 4 + 12) / 14 = 4.5714...
        // The stop would be 89.95, 10.05 away; the maximum is 2 x ATR = 9.1428..., so the stop is 90.857... -> 90.85
        TradePlan p = planner.plan(history(9000), Horizon.SWING, "test", 30).plan();
        assertThat(p.stop()).isEqualTo(Money.of("90.85"));
        assertThat(p.target()).isEqualTo(Money.of("118.30"));   // 100 + 2 x 9.15
        assertThat(p.entryLow()).isEqualTo(Money.of("98.86"));   // 98.857... rounded up
        assertThat(p.entryHigh()).isEqualTo(Money.of("101.14")); // 101.142... rounded down
        assertThat(p.maxHoldingDays()).isEqualTo(30);            // the rule's own limit
    }

    @Test
    void longTermNeedsSixtyDaysOfHistory() {
        PlanResult r = planner.plan(history(9800), Horizon.LONG_TERM, "test", null);
        assertThat(r.hasPlan()).isFalse();
        assertThat(r.noTradeReason()).isEqualTo("not enough history (15 of 60 days)");
    }
}
