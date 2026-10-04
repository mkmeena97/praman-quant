package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.PromotionProperties;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.strategy.StrategyCatalog;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class ValidationTest {

    static final PromotionProperties GATE = new PromotionProperties(1, 200, new BigDecimal("1.3"),
            new BigDecimal("0.7"), new BigDecimal("15"), new BigDecimal("0.8"), new BigDecimal("0.95"),
            new BigDecimal("0.7"), new BigDecimal("0.5"));

    static Validation validation(MarketData data) {
        return new Validation(data, new TradePlanner(EngineInvariantsTest.PLANS),
                new PositionSizer(EngineInvariantsTest.MODERATE, PositionSizerTestRates.UPSTOX),
                PositionSizerTestRates.UPSTOX, new EngineRules(new BigDecimal("1"), 20), Money.of("50000"),
                new TreeMap<>(), GATE);
    }

    @Test
    void walkForwardChoosesOnTrainingYearsOnlyAndTestsOnTheNextYear() {
        MarketData data = EngineInvariantsTest.randomMarket(4);
        Validation v = validation(data);
        List<Validation.Window> windows = v.walkForward("breakout", 1, LocalDate.of(2018, 1, 1),
                LocalDate.of(2019, 12, 1));
        assertThat(windows).hasSize(1);
        Validation.Window w = windows.get(0);
        assertThat(w.testYear()).isEqualTo(2019);
        assertThat(w.candidates()).hasSize(6);
        assertThat(w.candidates()).allSatisfy(c -> assertThat(c.to()).isEqualTo(LocalDate.of(2018, 12, 31)));
        double best = w.candidates().stream().mapToDouble(c -> Double.isNaN(c.sharpe()) ? -1e9 : c.sharpe()).max()
                .orElseThrow();
        assertThat(Double.isNaN(w.chosen().sharpe()) ? -1e9 : w.chosen().sharpe()).isEqualTo(best);
        assertThat(w.test().from()).isEqualTo(LocalDate.of(2019, 1, 1));
        assertThat(w.test().variant()).isEqualTo(w.chosen().variant());
        // nothing from the test year leaks into the choice: every training trade ended before it
        assertThat(w.candidates()).allSatisfy(c -> c.result().trades()
                .forEach(t -> assertThat(t.exitDate()).isBeforeOrEqualTo(LocalDate.of(2018, 12, 31))));
    }

    @Test
    void aLosingStrategyIsRejected() {
        MarketData data = EngineInvariantsTest.randomMarket(5);
        Validation v = validation(data);
        LocalDate from = LocalDate.of(2018, 1, 1);
        LocalDate to = LocalDate.of(2019, 12, 1);
        var base = v.run(StrategyCatalog.defaults("breakout"), "base", from, to);
        var stability = v.stability(StrategyCatalog.defaults("breakout"), from, to);
        var windows = v.walkForward("breakout", 1, from, to);
        var oos = v.outOfSample(windows, 13, stability, 1);
        var gate = v.gate(new LookAheadCheck.Result(50, List.of()), oos, base, stability);
        assertThat(gate.get(0).status()).isEqualTo(Validation.Status.PASS);           // no look-ahead
        assertThat(gate.get(1).status()).isEqualTo(Validation.Status.FAIL);           // far fewer than 200 trades
        assertThat(Validation.verdict(gate)).isEqualTo("REJECT");
        assertThat(oos.trials()).isEqualTo(13);
        List<String> report = ValidationReport.lines("breakout", "capital Rs 50,000.00, charges of Upstox",
                new LookAheadCheck.Result(50, List.of()), base, null, stability, List.of(), windows, 1, oos, gate,
                "REJECT");
        assertThat(report.get(0)).isEqualTo("VALIDATION of strategy family 'breakout' (capital Rs 50,000.00,"
                + " charges of Upstox)");
        assertThat(report.stream().anyMatch(l -> l.startsWith("   In plain words: "))).isTrue();
        assertThat(report.get(report.size() - 1)).startsWith("VERDICT: REJECT");
    }

    @Test
    void theVerdictNeedsEveryCheckToPass() {
        var pass = new Validation.GateRow("a", "", "", Validation.Status.PASS);
        var fail = new Validation.GateRow("b", "", "", Validation.Status.FAIL);
        var later = new Validation.GateRow("c", "", "", Validation.Status.NOT_CHECKED);
        assertThat(Validation.verdict(List.of(pass, pass))).isEqualTo("PROMOTE");
        assertThat(Validation.verdict(List.of(pass, later))).isEqualTo("NOT YET");
        assertThat(Validation.verdict(List.of(pass, later, fail))).isEqualTo("REJECT");
    }

    static Validation.OutOfSample oos(double net, java.util.Map<dev.pramanquant.regime.Regime, Validation.RegimeStats> m) {
        int trades = m.values().stream().mapToInt(Validation.RegimeStats::trades).sum();
        return new Validation.OutOfSample(trades, 1.5, 1.5, 5, 7, 1, 0.99, 10, null, 0.5, net, m);
    }

    @Test
    void profitMustNotComeFromOneMarketConditionOnly() {
        var up = dev.pramanquant.regime.Regime.UP_CALM;
        var down = dev.pramanquant.regime.Regime.DOWN_VOLATILE;
        var unknown = dev.pramanquant.regime.Regime.UNKNOWN;
        // all the profit from rising markets, a loss elsewhere: fails
        assertThat(Validation.regimeRow(oos(1000, java.util.Map.of(up, new Validation.RegimeStats(50, 3000, 2.0),
                down, new Validation.RegimeStats(50, -2000, 0.5)))).status()).isEqualTo(Validation.Status.FAIL);
        // profit in both: passes
        assertThat(Validation.regimeRow(oos(5000, java.util.Map.of(up, new Validation.RegimeStats(50, 3000, 2.0),
                down, new Validation.RegimeStats(50, 2000, 1.6)))).status()).isEqualTo(Validation.Status.PASS);
        // most trades before the Nifty history is long enough: cannot tell
        assertThat(Validation.regimeRow(oos(5000, java.util.Map.of(unknown, new Validation.RegimeStats(60, 3000, 2.0),
                up, new Validation.RegimeStats(40, 2000, 1.6)))).status()).isEqualTo(Validation.Status.NOT_CHECKED);
    }
}
