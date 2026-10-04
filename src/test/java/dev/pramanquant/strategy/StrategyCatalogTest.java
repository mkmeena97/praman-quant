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
}
