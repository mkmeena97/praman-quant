package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.strategy.BreakoutStrategy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Random markets (fixed seeds, so failures repeat): 60 stocks over 700 days with random walks, gaps, locked
 * days, missing days, splits and dividends, run through the real planner, sizer and breakout rule. Whatever
 * happens, the books must balance and no limit may be broken.
 */
class EngineInvariantsTest {

    static final RiskProperties MODERATE = new RiskProperties(1, "moderate", new BigDecimal("0.75"),
            new BigDecimal("25"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("1.5"), new BigDecimal("3"),
            4, new BigDecimal("40"), 60, new BigDecimal("0.7"), new BigDecimal("2"), new BigDecimal("5"),
            new BigDecimal("8"), new BigDecimal("10"), 6, new BigDecimal("25"));
    static final PlanProperties PLANS = new PlanProperties(1, 14,
            new PlanProperties.Rules(new BigDecimal("0.25"), 10, new BigDecimal("0.75"), new BigDecimal("2"),
                    new BigDecimal("2"), 10),
            new PlanProperties.Rules(new BigDecimal("0.5"), 60, new BigDecimal("2"), new BigDecimal("4"),
                    new BigDecimal("3"), 126));

    static MarketData randomMarket(long seed) {
        Random rnd = new Random(seed);
        int days = 700;
        List<LocalDate> cal = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            cal.add(LocalDate.of(2018, 1, 1).plusDays(i));
        }
        Map<String, SymbolSeries> series = new HashMap<>();
        Set<String> names = new HashSet<>();
        List<MarketData.Split> splits = new ArrayList<>();
        List<MarketData.Dividend> dividends = new ArrayList<>();
        for (int s = 0; s < 60; s++) {
            String name = "S" + s;
            names.add(name);
            double price = 20 + rnd.nextDouble() * 2000;
            // one possible 1:1 bonus; bars before it carry factor 0.5
            int splitDay = rnd.nextInt(4) == 0 ? 100 + rnd.nextInt(500) : -1;
            if (splitDay > 0) {
                splits.add(new MarketData.Split(name, splitDay, new BigDecimal("0.5")));
            }
            if (rnd.nextInt(3) == 0) {
                dividends.add(new MarketData.Dividend(name, 50 + rnd.nextInt(600), new BigDecimal("1.5")));
            }
            SymbolSeries.Builder b = SymbolSeries.builder(name, days);
            int lastDay = rnd.nextInt(10) == 0 ? 300 + rnd.nextInt(300) : days;  // some stop trading
            for (int d = 0; d < lastDay; d++) {
                if (d == splitDay) {
                    price /= 2;
                }
                if (rnd.nextInt(50) == 0) {
                    continue;  // a day without trading
                }
                double drift = rnd.nextGaussian() * 0.025 + (rnd.nextInt(40) == 0 ? rnd.nextGaussian() * 0.12 : 0);
                double open = Math.max(1, price * (1 + rnd.nextGaussian() * 0.01));
                double close = Math.max(1, price * (1 + drift));
                double high = Math.max(open, close) * (1 + rnd.nextDouble() * 0.02);
                double low = Math.min(open, close) * (1 - rnd.nextDouble() * 0.02);
                int o = (int) Math.round(open * 100);
                int c = (int) Math.round(close * 100);
                int h = Math.max(Math.max(o, c), (int) Math.round(high * 100));
                int l = Math.max(1, Math.min(Math.min(o, c), (int) Math.round(low * 100)));
                if (rnd.nextInt(100) == 0) {
                    h = l = o = c;  // locked at a circuit
                }
                long qty = 10_000 + rnd.nextInt(2_000_000);
                double factor = splitDay > 0 && d < splitDay ? 0.5 : 1.0;
                b.bar(d, o, h, l, c, qty, qty * c / 100.0, factor);
                price = c / 100.0;
            }
            series.put(name, b.build());
        }
        return new MarketData(new TradingCalendar(cal), series, Map.of(0, names, 300, names), splits, dividends,
                List.of(), List.of());
    }

    @Test
    void theBooksAlwaysBalanceAndNoLimitIsBroken() {
        int totalTrades = 0;
        for (long seed = 1; seed <= 5; seed++) {
            MarketData data = randomMarket(seed);
            BacktestResult r = new BacktestEngine(data, new BreakoutStrategy(), new TradePlanner(PLANS),
                    new PositionSizer(MODERATE, PositionSizerTestRates.UPSTOX), PositionSizerTestRates.UPSTOX,
                    new EngineRules(new BigDecimal("1"), 20))
                    .run(new BacktestSettings(LocalDate.of(2018, 1, 1), LocalDate.of(2019, 12, 31), Money.of("50000")));
            totalTrades += r.trades().size();
            for (EquityPoint e : r.equity()) {
                assertThat(e.cash().isNegative()).as("cash on %s", e.date()).isFalse();
                assertThat(e.equity()).isEqualTo(e.cash().plus(e.holdings()));
                assertThat(e.positions()).isLessThanOrEqualTo(4);
            }
            // Final cash = start + every closed trade's result; open trades have paid their cost and received dividends
            Money expected = Money.of("50000");
            for (Trade t : r.trades()) {
                expected = t.exitReason() == ExitReason.OPEN_AT_END
                        ? expected.minus(t.cost()).plus(t.dividends()) : expected.plus(t.netPnl());
                assertThat(t.entryQuantity()).isPositive();
                assertThat(t.exitDate()).isAfterOrEqualTo(t.entryDate());
                assertThat(t.entryDate()).isAfter(t.plan().signalDate());
                // the money adds up: price moves at reference prices - slippage - charges + dividends = net
                Money raw = t.exitReference().times(t.exitQuantity()).minus(t.entryReference().times(t.entryQuantity()));
                assertThat(raw.minus(t.slippage()).minus(t.buyCharges()).minus(t.sellCharges()).plus(t.dividends()))
                        .isEqualTo(t.netPnl());
                assertThat(t.slippage().isNegative()).isFalse();
            }
            EquityPoint last = r.equity().get(r.equity().size() - 1);
            assertThat(last.cash()).isEqualTo(expected);
        }
        assertThat(totalTrades).isGreaterThan(20);  // the random markets did exercise the engine
    }

    @Test
    void theSameInputsAlwaysGiveTheSameResult() {
        MarketData data = randomMarket(7);
        BacktestSettings settings = new BacktestSettings(LocalDate.of(2018, 1, 1), LocalDate.of(2019, 12, 31),
                Money.of("50000"));
        String first = null;
        for (int i = 0; i < 3; i++) {
            BacktestResult r = new BacktestEngine(data, new BreakoutStrategy(), new TradePlanner(PLANS),
                    new PositionSizer(MODERATE, PositionSizerTestRates.UPSTOX), PositionSizerTestRates.UPSTOX,
                    new EngineRules(new BigDecimal("1"), 20)).run(settings);
            String hash = BacktestRecords.resultHash(r);
            if (first == null) {
                first = hash;
                assertThat(r.trades()).isNotEmpty();
            }
            assertThat(hash).isEqualTo(first);
        }
        // and a fresh copy of the same market gives it too
        BacktestResult again = new BacktestEngine(randomMarket(7), new BreakoutStrategy(), new TradePlanner(PLANS),
                new PositionSizer(MODERATE, PositionSizerTestRates.UPSTOX), PositionSizerTestRates.UPSTOX,
                new EngineRules(new BigDecimal("1"), 20)).run(settings);
        assertThat(BacktestRecords.resultHash(again)).isEqualTo(first);
    }
}
