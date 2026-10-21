package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.strategy.BreakoutStrategy;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Phase 2 exit gate: a strategy that peeks at tomorrow is caught; an honest one passes. */
class LookAheadTrapTest {

    /**
     * The trap: buys any universe stock whose NEXT close is higher than today's. It reads tomorrow's bar straight
     * from the market data it was built with, which is exactly the kind of leak a careless feature introduces.
     */
    static final class PeeksAtTomorrow implements Strategy {
        private final MarketData data;

        PeeksAtTomorrow(MarketData data) {
            this.data = data;
        }

        public String name() {
            return "peeks-at-tomorrow";
        }

        public List<Signal> signals(MarketView view) {
            int today = data.calendar().indexOf(view.date());
            List<Signal> out = new ArrayList<>();
            for (String symbol : view.universe()) {
                SymbolSeries s = data.series(symbol);
                if (s == null) {
                    continue;
                }
                int b = s.barOn(today);
                int next = s.barOn(today + 1);
                if (b >= 0 && next >= 0 && s.closePaise(next) > s.closePaise(b)) {
                    out.add(new Signal(symbol, Horizon.SWING, name(), null, 1));
                }
            }
            return out;
        }
    }

    @Test
    void aStrategyThatReadsTomorrowIsCaught() {
        MarketData data = EngineInvariantsTest.randomMarket(3);
        LookAheadCheck.Result r = LookAheadCheck.run(data, PeeksAtTomorrow::new, 60, 40, 1);
        assertThat(r.passed()).isFalse();
        assertThat(r.differences()).isNotEmpty();
        assertThat(r.differences().get(0)).contains("with future data").contains("without it 0 signals");
    }

    @Test
    void theBreakoutRuleDoesNotLookAhead() {
        for (long seed = 1; seed <= 3; seed++) {
            MarketData data = EngineInvariantsTest.randomMarket(seed);
            LookAheadCheck.Result r = LookAheadCheck.run(data, d -> new BreakoutStrategy(), 60, 60, seed);
            assertThat(r.daysChecked()).isEqualTo(60);
            assertThat(r.differences()).isEmpty();
        }
    }

    @Test
    void theMomentumAndPullbackRulesDoNotLookAhead() {
        for (String family : List.of("momentum", "pullback")) {
            MarketData data = EngineInvariantsTest.randomMarket(9);
            var v = dev.pramanquant.strategy.StrategyCatalog.defaults(family);
            LookAheadCheck.Result r = LookAheadCheck.run(data, d -> dev.pramanquant.strategy.StrategyCatalog.create(v),
                    250, 80, 4);
            assertThat(r.differences()).as(family).isEmpty();
        }
    }

    @Test
    void theCutCopyHasNothingAfterTheDay() {
        MarketData data = EngineInvariantsTest.randomMarket(2);
        MarketData cut = data.truncatedAt(200);
        assertThat(cut.calendar().size()).isEqualTo(201);
        for (int s = 0; s < 60; s++) {
            SymbolSeries full = data.series("S" + s);
            SymbolSeries past = cut.series("S" + s);
            if (past != null) {
                assertThat(past.calendarIndexOfBar(past.bars() - 1)).isLessThanOrEqualTo(200);
                assertThat(past.bars()).isEqualTo(full.lastBarUpTo(200) + 1);
            }
        }
        // the same view on both: identical history up to the day
        var a = data.viewAt(200).history("S1").orElseThrow();
        var b = cut.viewAt(200).history("S1").orElseThrow();
        assertThat(b.size()).isEqualTo(a.size());
        assertThat(b.close(b.last())).isEqualTo(a.close(a.last()));
        assertThat(b.atr(14)).isEqualTo(a.atr(14));
    }

    @Test
    void theResultsSurpriseRuleDoesNotLookAhead() {
        MarketData base = EngineInvariantsTest.randomMarket(11);
        java.util.Random rnd = new java.util.Random(11);
        List<MarketData.ResultsEvent> events = new ArrayList<>();
        for (int s = 0; s < 60; s++) {
            for (int q = 0; q < 6; q++) {
                int first = 100 + q * 90 + rnd.nextInt(60);
                events.add(new MarketData.ResultsEvent("S" + s, first, first - 1 - rnd.nextInt(2)));
            }
        }
        MarketData data = base.withResultsEvents(events);
        var v = dev.pramanquant.strategy.StrategyCatalog.defaults("results");
        // A low threshold so that many days have signals to compare
        var loose = v.with("surprise", 0.5);
        int withSignals = 0;
        for (int d = 100; d < 650; d++) {
            withSignals += dev.pramanquant.strategy.StrategyCatalog.create(loose).signals(data.viewAt(d)).isEmpty() ? 0 : 1;
        }
        assertThat(withSignals).isGreaterThan(20);
        LookAheadCheck.Result r = LookAheadCheck.run(data, d -> dev.pramanquant.strategy.StrategyCatalog.create(loose),
                100, 120, 5);
        assertThat(r.differences()).isEmpty();
    }

    @Test
    void theRiskGuardsMarketFiltersDoNotLookAhead() {
        MarketData data = EngineInvariantsTest.randomMarket(7);
        for (int t = 210; t < data.calendar().size() - 1; t += 7) {
            MarketData cut = data.truncatedAt(t);
            assertThat(cut.breadthPct(t)).as("breadth on day %d", t).isEqualTo(data.breadthPct(t));
            assertThat(dev.pramanquant.regime.Trend.of(cut.viewAt(t).niftyCloses()))
                    .isEqualTo(dev.pramanquant.regime.Trend.of(data.viewAt(t).niftyCloses()));
        }
    }
}
