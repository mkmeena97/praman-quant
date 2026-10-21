package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.PlanResult;
import dev.pramanquant.plan.TradePlan;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.risk.Sizing;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import org.junit.jupiter.api.Test;

/** The portfolio brakes inside the engine: blocked days, the market filter and the correlated-pair rule. */
class GuardedEngineTest {

    static final int DAYS = 260;
    static final int SIGNAL_DAY = 250;
    static final RiskProperties MODERATE = new RiskProperties(3, "moderate", new BigDecimal("0.75"),
            new BigDecimal("25"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("1.5"), new BigDecimal("3"),
            4, new BigDecimal("40"), 60, new BigDecimal("0.7"), new BigDecimal("2"), new BigDecimal("5"),
            new BigDecimal("8"), new BigDecimal("10"), 6, new BigDecimal("25"));
    static final RiskGuard GUARD = new RiskGuard(MODERATE, new GuardProperties(20, 60, new BigDecimal("40"), true));

    static LocalDate day(int i) {
        return LocalDate.of(2025, 1, 1).plusDays(i);
    }

    static SymbolSeries series(String symbol, IntToDoubleFunction close) {
        SymbolSeries.Builder b = SymbolSeries.builder(symbol, DAYS);
        for (int i = 0; i < DAYS; i++) {
            int c = (int) Math.round(close.applyAsDouble(i) * 100);
            b.bar(i, c, c + 50, c - 50, c, 100_000, 1e9, 1.0);
        }
        return b.build();
    }

    /** Runs the engine with every symbol proposed on the signal day, a sizer that buys 100 x the size factor. */
    static BacktestResult run(Map<String, SymbolSeries> series, IntToDoubleFunction nifty, RiskGuard guard) {
        List<LocalDate> days = new ArrayList<>();
        double[] n = new double[DAYS];
        for (int i = 0; i < DAYS; i++) {
            days.add(day(i));
            n[i] = nifty.applyAsDouble(i);
        }
        MarketData data = new MarketData(new TradingCalendar(days), series, Map.of(0, Set.copyOf(series.keySet())),
                List.of(), List.of(), List.of(), List.of(), n);
        List<String> order = List.copyOf(series.keySet());
        Strategy all = new Strategy() {
            public String name() {
                return "all";
            }

            public List<Signal> signals(MarketView view) {
                return view.dayIndex() != SIGNAL_DAY ? List.of()
                        : order.stream().map(s -> new Signal(s, Horizon.SWING, "test", null, 1)).toList();
            }
        };
        BacktestEngine engine = new BacktestEngine(data, all, (h, horizon, rule, hd) -> PlanResult.of(new TradePlan(
                h.symbol(), Horizon.SWING, "test", h.date(h.last()), Money.of("100"), Money.of("90"),
                Money.of("1000"), Money.of("50"), Money.of("2000"), 10, BigDecimal.ONE)),
                r -> new Sizing(r.sizeFactor().multiply(BigDecimal.valueOf(100)).longValue(), Money.of("10"),
                        Money.of("20"), "test"),
                BacktestEngineTest.UPSTOX, new EngineRules(new BigDecimal("100"), 20), guard);
        return engine.run(new BacktestSettings(day(0), day(DAYS - 1), Money.of("10000000")));
    }

    static long bought(BacktestResult r, String symbol) {
        return r.trades().stream().filter(t -> t.symbol().equals(symbol)).mapToLong(Trade::entryQuantity).sum();
    }

    static double zigzag(int i) {
        return 200 + 0.2 * i + (i % 2 == 0 ? 2 : -2) * (1 + (i % 7) / 7.0);
    }

    @Test
    void aStockThatMovesWithOneAlreadyChosenIsBoughtAtHalfSize() {
        Map<String, SymbolSeries> s = new LinkedHashMap<>();
        s.put("AAA", series("AAA", GuardedEngineTest::zigzag));
        s.put("BBB", series("BBB", i -> 1.5 * zigzag(i)));            // the same moves: correlation 1
        s.put("CCC", series("CCC", i -> 300 + 0.2 * i + 3 * Math.sin(i * 0.37) * Math.cos(i * 1.9)));
        BacktestResult r = run(s, i -> 20000 + 10 * i, GUARD);
        assertThat(bought(r, "AAA")).isEqualTo(100);
        assertThat(bought(r, "BBB")).isEqualTo(50);
        assertThat(bought(r, "CCC")).isEqualTo(100);
        // Without the guard, all full size
        BacktestResult off = run(s, i -> 20000 + 10 * i, RiskGuard.OFF);
        assertThat(bought(off, "BBB")).isEqualTo(100);
    }

    @Test
    void noNewLongsWhileTheNiftyIsFalling() {
        Map<String, SymbolSeries> s = new LinkedHashMap<>();
        s.put("AAA", series("AAA", GuardedEngineTest::zigzag));
        BacktestResult r = run(s, i -> 30000 - 10 * i, GUARD);
        assertThat(r.trades()).isEmpty();
        assertThat(r.noTradeReasons()).containsEntry(
                "market falling (Nifty below its 200-day average, 50-day below 200-day)", 1);
        assertThat(run(s, i -> 30000 - 10 * i, RiskGuard.OFF).trades()).hasSize(1);
    }

    @Test
    void noNewLongsWhenMostStocksAreBelowTheirLongAverage() {
        Map<String, SymbolSeries> s = new LinkedHashMap<>();
        s.put("AAA", series("AAA", GuardedEngineTest::zigzag));
        s.put("DDD", series("DDD", i -> 500 - i));
        s.put("EEE", series("EEE", i -> 600 - i));
        BacktestResult r = run(s, i -> 20000 + 10 * i, GUARD);
        assertThat(r.trades()).isEmpty();
        assertThat(r.noTradeReasons().keySet()).allSatisfy(k -> assertThat(k).startsWith("weak market breadth (33%"));
    }
}
