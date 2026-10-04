package dev.pramanquant.strategy;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.util.List;
import org.junit.jupiter.api.Test;

class StrategyCatalogTest {

    @Test
    void theDefaultBreakoutIsTheOneAlreadyBacktested() {
        Variant d = StrategyCatalog.defaults("breakout");
        assertThat(d.id()).isEqualTo("breakout(hold=10, lookback=55, volume=1.5)");
        assertThat(StrategyCatalog.create(d).name()).isEqualTo(BreakoutStrategy.NAME);
    }

    @Test
    void stabilityMovesOneSettingAtATimeByTwentyPercent() {
        List<String> ids = StrategyCatalog.perturbations(StrategyCatalog.defaults("breakout"), 0.2).stream()
                .map(Variant::id).toList();
        assertThat(ids).containsExactly(
                "breakout(hold=8, lookback=55, volume=1.5)", "breakout(hold=12, lookback=55, volume=1.5)",
                "breakout(hold=10, lookback=44, volume=1.5)", "breakout(hold=10, lookback=66, volume=1.5)",
                "breakout(hold=10, lookback=55, volume=1.2)", "breakout(hold=10, lookback=55, volume=1.8)");
    }

    @Test
    void theWalkForwardGridIsSmallAndIncludesTheDefault() {
        List<Variant> grid = StrategyCatalog.grid("breakout");
        assertThat(grid).hasSize(6);
        assertThat(grid).contains(StrategyCatalog.defaults("breakout"));
        assertThat(StrategyCatalog.create(grid.get(0)).name()).isEqualTo("breakout-20d-vol1.5-hold10");
    }

    @Test
    void momentumAndPullbackHaveTheirRoadmapDefaults() {
        assertThat(StrategyCatalog.defaults("momentum").id())
                .isEqualTo("momentum(hold=30, lookback=126, skip=21, sma=200, top=10)");
        assertThat(StrategyCatalog.defaults("pullback").id()).isEqualTo("pullback(hold=10, rsi=40, sma=200)");
        assertThat(StrategyCatalog.perturbations(StrategyCatalog.defaults("momentum"), 0.2)).hasSize(10);
        assertThat(StrategyCatalog.perturbations(StrategyCatalog.defaults("pullback"), 0.2)).hasSize(6);
        assertThat(StrategyCatalog.grid("momentum")).hasSize(4);
        assertThat(StrategyCatalog.grid("pullback")).hasSize(4);
    }

    @Test
    void momentumProposesOnlyOnTheFirstTradingDayOfAMonthAndAtMostTop() {
        var data = dev.pramanquant.backtest.EngineInvariantsTestAccess.randomMarket(11);
        Strategy m = StrategyCatalog.create(StrategyCatalog.defaults("momentum"));
        int signalDays = 0;
        for (int c = 0; c < data.calendar().size(); c++) {
            var view = data.viewAt(c);
            List<Signal> s = m.signals(view);
            if (!view.firstTradingDayOfMonth()) {
                assertThat(s).isEmpty();
            } else if (!s.isEmpty()) {
                signalDays++;
                assertThat(s.size()).isLessThanOrEqualTo(10);
                for (int i = 1; i < s.size(); i++) {
                    assertThat(s.get(i).score()).isLessThanOrEqualTo(s.get(i - 1).score());
                }
                assertThat(s).allSatisfy(x -> assertThat(x.holdingDays()).isEqualTo(30));
            }
        }
        assertThat(signalDays).isGreaterThan(5);
    }
}
