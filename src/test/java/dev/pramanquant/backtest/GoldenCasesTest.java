package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The five golden cases (roadmap: "Golden tests"). Unlike the other engine tests, nothing here is stubbed: the
 * real trade planner, position sizer, cost model and engine run on one stock with Rs 50,000, the moderate risk
 * profile and Upstox charges. Every expected number was worked out separately, and every one can be checked by
 * hand in docs/golden-cases.xlsx, where each value is a visible formula. If a change to the plan, sizing, cost or
 * fill rules moves any of these numbers by one paisa, this test fails.
 *
 * <p>All cases share the same 20 days of history up to the signal close on day 19 (106.10), so they share one
 * plan: ATR 1.8393, 10-day low 102.55, stop 102.50, target 113.30, entry range
 * 105.65-106.55, and one size: 67 shares (loss at stop 372.49; 68 shares would lose
 * 376.78, over the 375 limit). They differ only in what happens after the signal.
 */
class GoldenCasesTest {

    static final String[][] HISTORY = {
            {"99.00", "100.10", "98.40", "99.50"},
            {"99.50", "100.60", "99.00", "100.20"},
            {"100.20", "100.90", "99.40", "99.80"},
            {"99.80", "100.70", "99.20", "100.30"},
            {"100.30", "101.00", "99.70", "100.10"},
            {"100.00", "101.20", "98.80", "100.40"},
            {"100.40", "101.60", "99.50", "101.00"},
            {"101.00", "101.90", "99.80", "100.20"},
            {"100.20", "100.90", "98.90", "99.60"},
            {"99.60", "100.80", "98.70", "100.50"},
            {"102.60", "103.60", "102.60", "103.00"},
            {"103.00", "104.10", "102.55", "103.60"},
            {"103.60", "104.00", "102.70", "103.20"},
            {"103.20", "104.50", "102.90", "104.00"},
            {"104.00", "104.90", "103.50", "104.40"},
            {"104.40", "104.70", "103.00", "104.10"},
            {"104.10", "105.30", "103.80", "104.90"},
            {"104.90", "105.80", "104.30", "105.30"},
            {"105.30", "105.70", "104.40", "105.00"},
            {"105.00", "107.30", "104.80", "106.10"}};

    static final RiskProperties MODERATE = new RiskProperties(2, "moderate", new BigDecimal("0.75"),
            new BigDecimal("25"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("1.5"), new BigDecimal("3"),
            4, new BigDecimal("40"), 60, new BigDecimal("0.7"), new BigDecimal("2"), new BigDecimal("5"),
            new BigDecimal("8"), new BigDecimal("10"), 6, new BigDecimal("25"));
    static final PlanProperties PLANS = new PlanProperties(1, 14,
            new PlanProperties.Rules(new BigDecimal("0.25"), 10, new BigDecimal("0.75"), new BigDecimal("2"),
                    new BigDecimal("2"), 10),
            new PlanProperties.Rules(new BigDecimal("0.5"), 60, new BigDecimal("2"), new BigDecimal("4"),
                    new BigDecimal("3"), 126));

    record Golden(BacktestResult result) {
        Trade trade() {
            assertThat(result.trades()).hasSize(1);
            return result.trades().get(0);
        }

        Money finalEquity() {
            return result.equity().get(result.equity().size() - 1).equity();
        }
    }

    static LocalDate day(int i) {
        return LocalDate.of(2025, 1, 1).plusDays(i);
    }

    static int paise(String rupees) {
        return new BigDecimal(rupees).movePointRight(2).intValueExact();
    }

    /** History plus the case's days; a 1:1 bonus goes ex on splitDay (or none if -1). Signal at the close of day 19. */
    static Golden run(String[][] after, int splitDay) {
        List<String[]> bars = new ArrayList<>(List.of(HISTORY));
        bars.addAll(List.of(after));
        List<LocalDate> days = new ArrayList<>();
        SymbolSeries.Builder b = SymbolSeries.builder("GOLD", bars.size());
        for (int i = 0; i < bars.size(); i++) {
            days.add(day(i));
            String[] x = bars.get(i);
            double factor = splitDay >= 0 && i < splitDay ? 0.5 : 1.0;
            b.bar(i, paise(x[0]), paise(x[1]), paise(x[2]), paise(x[3]), 1_000_000, 1e9, factor);
        }
        List<MarketData.Split> splits = splitDay >= 0
                ? List.of(new MarketData.Split("GOLD", splitDay, new BigDecimal("0.5"))) : List.of();
        MarketData data = new MarketData(new TradingCalendar(days), Map.of("GOLD", b.build()), Map.of(0, Set.of("GOLD")),
                splits, List.of(), List.of(), List.of());
        Strategy signalOnDay19 = new Strategy() {
            public String name() {
                return "golden";
            }

            public List<Signal> signals(MarketView view) {
                return view.date().equals(day(19))
                        ? List.of(new Signal("GOLD", Horizon.SWING, "golden", null, 1)) : List.of();
            }
        };
        BacktestResult r = new BacktestEngine(data, signalOnDay19, new TradePlanner(PLANS),
                new PositionSizer(MODERATE, PositionSizerTestRates.UPSTOX), PositionSizerTestRates.UPSTOX,
                new EngineRules(new BigDecimal("1"), 20))
                .run(new BacktestSettings(day(0), day(bars.size() - 1), Money.of("50000")));
        return new Golden(r);
    }

    @Test
    void case1_Target() {
        Golden g = run(new String[][] {
            {"106.20", "107.00", "105.90", "106.80"},
            {"106.80", "110.50", "106.50", "110.00"},
            {"110.00", "113.60", "109.80", "113.10"}}, -1);
        Trade t = g.trade();
        assertThat(t.entryDate()).isEqualTo(day(20));
        assertThat(t.entryQuantity()).isEqualTo(67);
        assertThat(t.entryPrice()).isEqualTo(Money.of("106.31"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("31.94"));
        assertThat(t.exitDate()).isEqualTo(day(22));
        assertThat(t.exitReason()).isEqualTo(ExitReason.TARGET);
        assertThat(t.exitQuantity()).isEqualTo(67);
        assertThat(t.exitPrice()).isEqualTo(Money.of("113.18"));
        assertThat(t.sellCharges()).isEqualTo(Money.of("55.48"));
        assertThat(t.netPnl()).isEqualTo(Money.of("372.87"));
        assertThat(g.finalEquity()).isEqualTo(Money.of("50372.87"));
    }
    @Test
    void case2_Stop() {
        Golden g = run(new String[][] {
            {"106.40", "106.90", "104.90", "105.20"},
            {"105.20", "105.60", "102.10", "102.60"}}, -1);
        Trade t = g.trade();
        assertThat(t.entryDate()).isEqualTo(day(20));
        assertThat(t.entryQuantity()).isEqualTo(67);
        assertThat(t.entryPrice()).isEqualTo(Money.of("106.51"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("31.94"));
        assertThat(t.exitDate()).isEqualTo(day(21));
        assertThat(t.exitReason()).isEqualTo(ExitReason.STOP);
        assertThat(t.exitQuantity()).isEqualTo(67);
        assertThat(t.exitPrice()).isEqualTo(Money.of("102.39"));
        assertThat(t.sellCharges()).isEqualTo(Money.of("54.46"));
        assertThat(t.netPnl()).isEqualTo(Money.of("-362.44"));
        assertThat(g.finalEquity()).isEqualTo(Money.of("49637.56"));
    }
    @Test
    void case3_GapThroughStop() {
        Golden g = run(new String[][] {
            {"105.80", "106.70", "105.10", "106.30"},
            {"101.20", "102.00", "100.50", "101.60"}}, -1);
        Trade t = g.trade();
        assertThat(t.entryDate()).isEqualTo(day(20));
        assertThat(t.entryQuantity()).isEqualTo(67);
        assertThat(t.entryPrice()).isEqualTo(Money.of("105.91"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("31.93"));
        assertThat(t.exitDate()).isEqualTo(day(21));
        assertThat(t.exitReason()).isEqualTo(ExitReason.STOP_GAP);
        assertThat(t.exitQuantity()).isEqualTo(67);
        assertThat(t.exitPrice()).isEqualTo(Money.of("101.09"));
        assertThat(t.sellCharges()).isEqualTo(Money.of("54.46"));
        assertThat(t.netPnl()).isEqualTo(Money.of("-409.33"));
        assertThat(g.finalEquity()).isEqualTo(Money.of("49590.67"));
    }
    @Test
    void case4_TimeLimit() {
        Golden g = run(new String[][] {
            {"106.00", "106.80", "105.40", "106.50"},
            {"106.50", "107.40", "106.00", "107.10"},
            {"107.10", "107.90", "106.30", "106.90"},
            {"106.90", "107.60", "105.80", "106.20"},
            {"106.20", "107.10", "105.50", "106.80"},
            {"106.80", "108.20", "106.40", "107.70"},
            {"107.70", "108.60", "107.00", "108.10"},
            {"108.10", "108.90", "107.20", "107.50"},
            {"107.50", "108.40", "106.90", "108.00"},
            {"108.00", "108.80", "107.60", "108.30"},
            {"108.40", "109.00", "107.90", "108.70"}}, -1);
        Trade t = g.trade();
        assertThat(t.entryDate()).isEqualTo(day(20));
        assertThat(t.entryQuantity()).isEqualTo(67);
        assertThat(t.entryPrice()).isEqualTo(Money.of("106.11"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("31.94"));
        assertThat(t.exitDate()).isEqualTo(day(30));
        assertThat(t.exitReason()).isEqualTo(ExitReason.TIME_LIMIT);
        assertThat(t.exitQuantity()).isEqualTo(67);
        assertThat(t.exitPrice()).isEqualTo(Money.of("108.29"));
        assertThat(t.sellCharges()).isEqualTo(Money.of("54.47"));
        assertThat(t.netPnl()).isEqualTo(Money.of("59.65"));
        assertThat(g.finalEquity()).isEqualTo(Money.of("50059.65"));
    }
    @Test
    void case5_BonusThenTarget() {
        Golden g = run(new String[][] {
            {"106.10", "106.90", "105.70", "106.50"},
            {"106.50", "108.00", "106.20", "107.60"},
            {"53.90", "54.60", "53.50", "54.30"},
            {"54.30", "55.80", "54.10", "55.60"},
            {"55.60", "56.90", "55.40", "56.70"}}, 22);
        Trade t = g.trade();
        assertThat(t.entryDate()).isEqualTo(day(20));
        assertThat(t.entryQuantity()).isEqualTo(67);
        assertThat(t.entryPrice()).isEqualTo(Money.of("106.21"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("31.94"));
        assertThat(t.exitDate()).isEqualTo(day(24));
        assertThat(t.exitReason()).isEqualTo(ExitReason.TARGET);
        assertThat(t.exitQuantity()).isEqualTo(134);
        assertThat(t.exitPrice()).isEqualTo(Money.of("56.59"));
        assertThat(t.sellCharges()).isEqualTo(Money.of("55.48"));
        assertThat(t.netPnl()).isEqualTo(Money.of("379.57"));
        assertThat(g.finalEquity()).isEqualTo(Money.of("50379.57"));
    }
}
