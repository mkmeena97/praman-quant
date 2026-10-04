package dev.pramanquant.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HistoryTest {

    /** Five days; a 1:1 bonus goes ex on day 3, so days 0-2 carry factor 0.5. Raw closes 200, 202, 204, 103, 104. */
    static MarketData data() {
        List<LocalDate> days = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            days.add(LocalDate.of(2026, 1, 5).plusDays(i));
        }
        SymbolSeries abc = SymbolSeries.builder("ABC", 5)
                .bar(0, 19800, 20100, 19700, 20000, 1000, 200_000, 0.5)
                .bar(1, 20000, 20300, 19900, 20200, 1000, 202_000, 0.5)
                .bar(2, 20200, 20500, 20100, 20400, 1000, 204_000, 0.5)
                .bar(3, 10200, 10400, 10100, 10300, 2000, 206_000, 1.0)
                .bar(4, 10300, 10500, 10200, 10400, 2000, 208_000, 1.0)
                .build();
        return new MarketData(new TradingCalendar(days), Map.of("ABC", abc), Map.of(0, Set.of("ABC")),
                List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void aViewCannotReadAnyLaterBar() {
        History h = data().viewAt(2).history("ABC").orElseThrow();
        assertThat(h.size()).isEqualTo(3);
        assertThat(h.date(h.last())).isEqualTo(LocalDate.of(2026, 1, 7));
        assertThat(h.close(2)).isEqualTo(204.0);
        assertThatThrownBy(() -> h.close(3)).isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessageContaining("cannot be read");
        assertThatThrownBy(() -> h.high(-1)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void pricesAreAdjustedOnlyForBonusesThatHaveAlreadyHappened() {
        // Before the ex-date the view shows raw prices: the bonus is still in the future
        History before = data().viewAt(2).history("ABC").orElseThrow();
        assertThat(before.close(0)).isEqualTo(200.0);
        // After it, earlier days are restated in the new shares and volumes doubled
        History after = data().viewAt(4).history("ABC").orElseThrow();
        assertThat(after.close(0)).isEqualTo(100.0);
        assertThat(after.close(2)).isEqualTo(102.0);
        assertThat(after.close(4)).isEqualTo(104.0);
        assertThat(after.volume(0)).isEqualTo(2000.0);
        assertThat(after.lastClose()).isEqualByComparingTo("104.00");
    }

    @Test
    void indicatorsUseOnlyBarsUpToTheViewDay() {
        History h = data().viewAt(2).history("ABC").orElseThrow();
        // true ranges on days 1 and 2: 4.00 and 4.00 (high-low; previous close inside the range)
        assertThat(h.atr(2)).isEqualTo(4.0);
        assertThat(h.atr(3)).isNaN();  // needs a day before day 0
        assertThat(h.lowestLow(3)).isEqualTo(197.0);
        assertThat(h.highestHighBefore(2)).isEqualTo(203.0);
        assertThat(h.averageTradedValue(3)).isEqualTo(202_000.0);
    }

    @Test
    void theUniverseIsTheLatestListStartingOnOrBeforeTheDay() {
        assertThat(data().viewAt(0).universe()).containsExactly("ABC");
    }

    @Test
    void averagesReturnsAndRsiWorkedByHand() {
        // closes 10, 11, 10.5, 11.5, 11: changes +1, -0.5, +1, -0.5
        List<LocalDate> days = new ArrayList<>();
        SymbolSeries.Builder b = SymbolSeries.builder("RSI", 5);
        int[] closes = {1000, 1100, 1050, 1150, 1100};
        for (int i = 0; i < 5; i++) {
            days.add(LocalDate.of(2026, 2, 2).plusDays(i));
            b.bar(i, closes[i], closes[i] + 10, closes[i] - 10, closes[i], 100, 1000, 1.0);
        }
        MarketData data = new MarketData(new TradingCalendar(days), Map.of("RSI", b.build()), Map.of(0, Set.of("RSI")),
                List.of(), List.of(), List.of(), List.of());
        History h = data.viewAt(4).history("RSI").orElseThrow();
        assertThat(h.sma(3)).isEqualTo(11.0);                                    // (10.5 + 11.5 + 11) / 3
        assertThat(h.returnOver(4, 1)).isCloseTo(0.15, org.assertj.core.data.Offset.offset(1e-12)); // 11.5 / 10 - 1
        assertThat(h.rsi(4, 0)).isCloseTo(200.0 / 3, org.assertj.core.data.Offset.offset(1e-9));   // gains 2, losses 1
        assertThat(h.rsi(2, 1)).isCloseTo(200.0 / 3, org.assertj.core.data.Offset.offset(1e-9));   // -0.5, +1
        assertThat(h.rsi(4, 1)).isNaN();                                          // needs a day before day 0
        assertThat(h.returnOver(5, 0)).isNaN();
    }

    @Test
    void theViewKnowsTheFirstTradingDayOfAMonthAndTheNiftySoFar() {
        List<LocalDate> days = List.of(LocalDate.of(2026, 1, 29), LocalDate.of(2026, 1, 30), LocalDate.of(2026, 2, 2),
                LocalDate.of(2026, 2, 3));
        MarketData data = new MarketData(new TradingCalendar(days), Map.of(), Map.of(), List.of(), List.of(), List.of(),
                List.of(), new double[] {100, Double.NaN, 102, 103});
        assertThat(data.viewAt(1).firstTradingDayOfMonth()).isFalse();
        assertThat(data.viewAt(2).firstTradingDayOfMonth()).isTrue();
        assertThat(data.viewAt(2).niftyCloses()).containsExactly(100.0, 102.0);  // the missing day left out
        assertThat(data.truncatedAt(2).viewAt(2).niftyCloses()).containsExactly(100.0, 102.0);
    }
}
