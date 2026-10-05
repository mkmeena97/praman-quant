package dev.pramanquant.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ResultsSurpriseStrategyTest {

    static final int DAYS = 10;

    /** Closes in rupees per day; open = high = low = close. */
    static SymbolSeries series(String symbol, double... closes) {
        SymbolSeries.Builder b = SymbolSeries.builder(symbol, DAYS);
        for (int d = 0; d < closes.length; d++) {
            int p = (int) Math.round(closes[d] * 100);
            b.bar(d, p, p, p, p, 100_000, 100_000 * closes[d], 1.0);
        }
        return b.build();
    }

    /**
     * Results of WIN and LOSE are published after the close of day 4 (first session day 5). By the close of day 6,
     * WIN is up 10% and LOSE down 5%; the two others are flat, so the universe average is +1.25%.
     */
    static MarketData market() {
        List<LocalDate> cal = new ArrayList<>();
        for (int i = 0; i < DAYS; i++) {
            cal.add(LocalDate.of(2024, 1, 1).plusDays(i));
        }
        double[] flat = {100, 100, 100, 100, 100, 100, 100, 100, 100, 100};
        Map<String, SymbolSeries> s = new HashMap<>();
        s.put("WIN", series("WIN", 100, 100, 100, 100, 100, 106, 110, 111, 112, 113));
        s.put("LOSE", series("LOSE", 100, 100, 100, 100, 100, 97, 95, 95, 95, 95));
        s.put("FLAT1", series("FLAT1", flat));
        s.put("FLAT2", series("FLAT2", flat));
        MarketData m = new MarketData(new TradingCalendar(cal), s, Map.of(0, Set.of("WIN", "LOSE", "FLAT1", "FLAT2")),
                List.of(), List.of(), List.of(), List.of());
        return m.withResultsEvents(List.of(new MarketData.ResultsEvent("WIN", 5, 4),
                new MarketData.ResultsEvent("LOSE", 5, 4)));
    }

    @Test
    void buysOnlyTheStockThatBeatTheAverageByMoreThanTheThreshold() {
        MarketData m = market();
        ResultsSurpriseStrategy rule = new ResultsSurpriseStrategy(5, 30);
        assertThat(rule.signals(m.viewAt(5))).isEmpty();  // first session: the reaction is not complete yet
        List<Signal> day6 = rule.signals(m.viewAt(6));
        assertThat(day6).hasSize(1);
        assertThat(day6.get(0).symbol()).isEqualTo("WIN");
        assertThat(day6.get(0).score()).isCloseTo(0.10 - 0.0125, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(day6.get(0).holdingDays()).isEqualTo(30);
        assertThat(rule.signals(m.viewAt(7))).isEmpty();  // one chance only
        assertThat(new ResultsSurpriseStrategy(9, 30).signals(m.viewAt(6))).isEmpty();  // 8.75% is not above 9%
    }

    @Test
    void aResultsEventDoesNotExistBeforeItsFirstSession() {
        MarketData m = market();
        assertThat(m.truncatedAt(4).resultsWithFirstSession(5)).isEmpty();
        assertThat(m.truncatedAt(5).resultsWithFirstSession(5)).hasSize(2);
        assertThatThrownBy(() -> m.viewAt(5).closeOn("WIN", 6)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> m.viewAt(5).resultsFirstTradedSessionsAgo(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theCatalogKnowsTheRule() {
        var d = StrategyCatalog.defaults("results");
        assertThat(d.id()).isEqualTo("results(hold=30, surprise=5)");
        assertThat(StrategyCatalog.grid("results")).hasSize(4);
        assertThat(StrategyCatalog.create(d).name()).isEqualTo("results-surprise5.0-hold30");
    }
}
