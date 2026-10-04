package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.PlanResult;
import dev.pramanquant.plan.TradePlan;
import dev.pramanquant.risk.Sizing;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * One stock, one signal on day 5, a fixed plan (entry 99-101, stop 95, target 110) and a fixed size of 10 shares,
 * so every rupee can be worked out by hand. Charges are Upstox's, slippage 0.1% against us.
 *
 * <p>Common to every scenario that buys: the day-6 open is 100.00, the fill 100.10 (100.10 x 10 = 1,001.00),
 * buy charges 24.79 (brokerage 20, STT 1, exchange 0.03, SEBI 0.00, stamp 0.15, GST 3.61), so the purchase costs
 * 1,025.79. A sale of 10 shares costs 48.24 in charges at any of these prices (brokerage 20, STT 1, exchange
 * 0.03, SEBI 0.00, DP 20, GST 7.21).
 */
class BacktestEngineTest {

    static final CostModel UPSTOX = new CostModel("Upstox", new CostProperties.Delivery(new BigDecimal("20"),
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("20"), new BigDecimal("0.1")));
    static final EngineRules RULES = new EngineRules(new BigDecimal("1"), 20);
    static final int DAYS = 20;
    static final int SIGNAL_DAY = 5;

    static LocalDate day(int i) {
        return LocalDate.of(2026, 3, 2).plusDays(i);
    }

    /** A market of quiet days (open 100, high 101, low 99, close 100) with chosen days replaced. */
    static final class Scenario {
        final Map<Integer, int[]> bars = new HashMap<>();
        final List<MarketData.Split> splits = new ArrayList<>();
        final List<MarketData.Dividend> dividends = new ArrayList<>();
        final List<MarketData.ExitEvent> events = new ArrayList<>();
        int holdingDays = 10;

        Scenario bar(int day, String open, String high, String low, String close) {
            bars.put(day, new int[] {p(open), p(high), p(low), p(close)});
            return this;
        }

        static int p(String rupees) {
            return new BigDecimal(rupees).movePointRight(2).intValueExact();
        }

        BacktestResult run() {
            List<LocalDate> days = new ArrayList<>();
            SymbolSeries.Builder b = SymbolSeries.builder("ABC", DAYS);
            for (int i = 0; i < DAYS; i++) {
                days.add(day(i));
                int[] x = bars.getOrDefault(i, new int[] {10000, 10100, 9900, 10000});
                b.bar(i, x[0], x[1], x[2], x[3], 100_000, 1e9, 1.0);
            }
            MarketData data = new MarketData(new TradingCalendar(days), Map.of("ABC", b.build()),
                    Map.of(0, Set.of("ABC")), splits, dividends, events, List.of());
            TradePlan plan = new TradePlan("ABC", Horizon.SWING, "test", day(SIGNAL_DAY), Money.of("100"),
                    Money.of("99"), Money.of("101"), Money.of("95"), Money.of("110"), holdingDays, new BigDecimal("2"));
            Strategy oneSignal = new Strategy() {
                public String name() {
                    return "one signal";
                }

                public List<Signal> signals(MarketView view) {
                    return view.date().equals(day(SIGNAL_DAY))
                            ? List.of(new Signal("ABC", Horizon.SWING, "test", null, 1)) : List.of();
                }
            };
            BacktestEngine engine = new BacktestEngine(data, oneSignal, (h, horizon, rule, hd) -> PlanResult.of(plan),
                    r -> new Sizing(10, Money.of("60"), Money.of("80"), "test"), UPSTOX, RULES);
            return engine.run(new BacktestSettings(day(0), day(DAYS - 1), Money.of("100000")));
        }
    }

    static Trade only(BacktestResult r) {
        assertThat(r.trades()).hasSize(1);
        return r.trades().get(0);
    }

    static Money finalEquity(BacktestResult r) {
        return r.equity().get(r.equity().size() - 1).equity();
    }

    @Test
    void buysAtTheNextOpenAndSellsAtTheTarget() {
        BacktestResult r = new Scenario().bar(7, "103", "111", "102", "108").run();
        Trade t = only(r);
        assertThat(t.entryDate()).isEqualTo(day(6));
        assertThat(t.entryPrice()).isEqualTo(Money.of("100.10"));
        assertThat(t.buyCharges()).isEqualTo(Money.of("24.79"));
        assertThat(t.exitDate()).isEqualTo(day(7));
        assertThat(t.exitReason()).isEqualTo(ExitReason.TARGET);
        assertThat(t.exitPrice()).isEqualTo(Money.of("109.89"));   // 110 less 0.1%
        assertThat(t.sellCharges()).isEqualTo(Money.of("48.24"));
        assertThat(t.netPnl()).isEqualTo(Money.of("24.87"));       // 1,098.90 - 48.24 - 1,025.79
        // slippage: bought at 100.10 instead of the open of 100, sold at 109.89 instead of the target of 110
        assertThat(t.entryReference()).isEqualTo(Money.of("100.00"));
        assertThat(t.exitReference()).isEqualTo(Money.of("110.00"));
        assertThat(t.slippage()).isEqualTo(Money.of("2.10"));       // 10 x 0.10 + 10 x 0.11
        assertThat(finalEquity(r)).isEqualTo(Money.of("100024.87"));
        // the day of the purchase: cash 98,974.21 plus 10 shares at the close of 100
        assertThat(r.equity().get(6).cash()).isEqualTo(Money.of("98974.21"));
        assertThat(r.equity().get(6).equity()).isEqualTo(Money.of("99974.21"));
    }

    @Test
    void neverChasesAGapAboveTheEntryRange() {
        BacktestResult r = new Scenario().bar(6, "101.50", "103", "101", "102").run();
        assertThat(r.trades()).isEmpty();
        assertThat(r.noTradeReasons()).containsEntry("opened above the entry range (gap not chased)", 1);
        assertThat(finalEquity(r)).isEqualTo(Money.of("100000.00"));
    }

    @Test
    void aGapThroughTheStopFillsAtTheWorseOpen() {
        Trade t = only(new Scenario().bar(7, "94", "96", "93", "95").run());
        assertThat(t.exitReason()).isEqualTo(ExitReason.STOP_GAP);
        assertThat(t.exitPrice()).isEqualTo(Money.of("93.90"));    // 94 less 0.1%, not the stop of 95
        assertThat(t.netPnl()).isEqualTo(Money.of("-135.03"));
    }

    @Test
    void touchingStopAndTargetOnTheSameDayCountsAsALoss() {
        Trade t = only(new Scenario().bar(7, "100", "111", "94", "105").run());
        assertThat(t.exitReason()).isEqualTo(ExitReason.STOP);
        assertThat(t.exitPrice()).isEqualTo(Money.of("94.90"));
        assertThat(t.netPnl()).isEqualTo(Money.of("-125.03"));
    }

    @Test
    void sellsAtTheNextOpenOnceTheTimeLimitHasPassed() {
        Scenario s = new Scenario().bar(8, "104", "105", "103", "104");
        s.holdingDays = 2;  // days 6 and 7 held; sold at the open of day 8
        Trade t = only(s.run());
        assertThat(t.exitReason()).isEqualTo(ExitReason.TIME_LIMIT);
        assertThat(t.exitDate()).isEqualTo(day(8));
        assertThat(t.exitPrice()).isEqualTo(Money.of("103.89"));
        assertThat(t.netPnl()).isEqualTo(Money.of("-35.13"));
    }

    @Test
    void noFillWhenTheStockIsLockedAtACircuitLimit() {
        BacktestResult r = new Scenario().bar(6, "100", "100", "100", "100").run();
        assertThat(r.trades()).isEmpty();
        assertThat(r.noTradeReasons()).containsEntry("no fill: locked at a circuit limit", 1);
    }

    @Test
    void aBonusDuringTheTradeDoublesTheSharesAndHalvesTheStopAndTarget() {
        Scenario s = new Scenario();
        for (int i = 7; i < DAYS; i++) {
            s.bar(i, "51", "52", "50", "51");  // after the 1:1 bonus the price is about half
        }
        s.bar(8, "52", "56", "51", "55");      // target 110 becomes 55
        s.splits.add(new MarketData.Split("ABC", 7, new BigDecimal("0.5")));
        Trade t = only(s.run());
        assertThat(t.exitReason()).isEqualTo(ExitReason.TARGET);
        assertThat(t.entryQuantity()).isEqualTo(10);
        assertThat(t.exitQuantity()).isEqualTo(20);
        assertThat(t.exitPrice()).isEqualTo(Money.of("54.94"));   // 55 less 0.1%
        assertThat(t.netPnl()).isEqualTo(Money.of("24.77"));      // 20 x 54.94 - 48.24 - 1,025.79
    }

    @Test
    void dividendsArePaidToTheHolder() {
        Scenario s = new Scenario().bar(8, "103", "111", "102", "108");
        s.dividends.add(new MarketData.Dividend("ABC", 7, new BigDecimal("2")));
        Trade t = only(s.run());
        assertThat(t.dividends()).isEqualTo(Money.of("20.00"));
        assertThat(t.netPnl()).isEqualTo(Money.of("44.87"));
    }

    @Test
    void sellsBeforeAnAnnouncedDemerger() {
        Scenario s = new Scenario().bar(7, "102", "103", "101", "102");
        s.events.add(new MarketData.ExitEvent("ABC", 9, 6, "DEMERGER"));  // known on day 6, ex-date day 9
        Trade t = only(s.run());
        assertThat(t.exitReason()).isEqualTo(ExitReason.CORPORATE_EVENT);
        assertThat(t.exitDate()).isEqualTo(day(7));
        assertThat(t.exitPrice()).isEqualTo(Money.of("101.89"));
        assertThat(t.netPnl()).isEqualTo(Money.of("-55.13"));
    }

    @Test
    void aStockThatStopsTradingIsWrittenOffAtZero() {
        // The stock trades only up to day 7: build the market by hand with no bars after that.
        List<LocalDate> days = new ArrayList<>();
        SymbolSeries.Builder b = SymbolSeries.builder("ABC", 40);
        for (int i = 0; i < 40; i++) {
            days.add(day(i));
            if (i <= 7) {
                b.bar(i, 10000, 10100, 9900, 10000, 100_000, 1e9, 1.0);
            }
        }
        MarketData data = new MarketData(new TradingCalendar(days), Map.of("ABC", b.build()), Map.of(0, Set.of("ABC")),
                List.of(), List.of(), List.of(), List.of());
        TradePlan plan = new TradePlan("ABC", Horizon.SWING, "test", day(SIGNAL_DAY), Money.of("100"),
                Money.of("99"), Money.of("101"), Money.of("95"), Money.of("110"), 10, new BigDecimal("2"));
        Strategy oneSignal = new Strategy() {
            public String name() {
                return "one signal";
            }

            public List<Signal> signals(MarketView view) {
                return view.date().equals(day(SIGNAL_DAY))
                        ? List.of(new Signal("ABC", Horizon.SWING, "test", null, 1)) : List.of();
            }
        };
        BacktestResult r = new BacktestEngine(data, oneSignal, (h, hz, rule, hd) -> PlanResult.of(plan),
                req -> new Sizing(10, Money.of("60"), Money.of("80"), "test"), UPSTOX, RULES)
                .run(new BacktestSettings(day(0), day(39), Money.of("100000")));
        Trade t = only(r);
        assertThat(t.exitReason()).isEqualTo(ExitReason.NO_TRADING);
        assertThat(t.exitDate()).isEqualTo(day(27));               // the 20th trading day without a trade
        assertThat(t.netPnl()).isEqualTo(Money.of("-1025.79"));    // everything paid is lost
    }

    @Test
    void theStrategyNeverSeesADayAfterTheDecisionDay() {
        List<LocalDate> seen = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        List<LocalDate> days = new ArrayList<>();
        SymbolSeries.Builder b = SymbolSeries.builder("ABC", 5);
        for (int i = 0; i < 5; i++) {
            days.add(day(i));
            b.bar(i, 10000, 10100, 9900, 10000, 100_000, 1e9, 1.0);
        }
        MarketData data = new MarketData(new TradingCalendar(days), Map.of("ABC", b.build()), Map.of(0, Set.of("ABC")),
                List.of(), List.of(), List.of(), List.of());
        Strategy spy = new Strategy() {
            public String name() {
                return "spy";
            }

            public List<Signal> signals(MarketView view) {
                var h = view.history("ABC").orElseThrow();
                seen.add(h.date(h.last()));
                sizes.add(h.size());
                assertThat(h.date(h.last())).isEqualTo(view.date());
                return List.of();
            }
        };
        new BacktestEngine(data, spy, (h, hz, rule, hd) -> PlanResult.noTrade("x"), req -> Sizing.none("x"), UPSTOX,
                RULES).run(new BacktestSettings(day(0), day(4), Money.of("100000")));
        // decisions are made at the close of days 0-3 (not on the last day, nothing could fill after it)
        assertThat(seen).containsExactly(day(0), day(1), day(2), day(3));
        assertThat(sizes).containsExactly(1, 2, 3, 4);
    }
}
