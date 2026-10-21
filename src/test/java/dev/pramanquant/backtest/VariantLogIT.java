package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import dev.pramanquant.money.Money;
import dev.pramanquant.strategy.StrategyCatalog;
import java.time.LocalDate;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class VariantLogIT {

    @Autowired VariantLog log;
    @Autowired JdbcTemplate jdbc;

    @Test
    void everyVariantTriedIsCountedOnceAndKept() {
        jdbc.update("delete from strategy_variant");
        jdbc.update("delete from validation_run");
        long id = log.startValidation("breakout", "abc1234", "c".repeat(64), "d".repeat(64));
        BacktestResult r = BacktestRunStoreIT.result();
        BacktestSettings s = new BacktestSettings(BacktestRunStoreIT.D1, BacktestRunStoreIT.D2, Money.of("50000"));
        BacktestMetrics m = BacktestMetrics.of(s, r, new TreeMap<>());
        var base = StrategyCatalog.defaults("breakout");
        var run = new Validation.Run(base, "base", s.from(), s.to(), r, m, Stats.dailyReturns(r.equity()));
        log.log(id, run, "");
        log.log(id, run, "");  // the same variant again (for example on another period) is still one trial
        log.log(id, new Validation.Run(base.with("lookback", 20.0), "grid", s.from(), s.to(), r, m,
                Stats.dailyReturns(r.equity())), "");
        assertThat(log.distinctVariants("breakout")).isEqualTo(2);
        log.log(id, run, " +brakes(risk v3)");  // the same rule under other portfolio rules is another trial
        assertThat(log.distinctVariants("breakout")).isEqualTo(3);
        log.finishValidation(id, "REJECT", "report text");
        assertThat(jdbc.queryForObject("select verdict from validation_run where id = ?", String.class, id))
                .isEqualTo("REJECT");
        assertThat(jdbc.queryForObject("select count(*) from strategy_variant where validation_id = ?", Integer.class,
                id)).isEqualTo(4);
        assertThat(LocalDate.of(2024, 1, 1)).isEqualTo(BacktestRunStoreIT.D1);
    }
}
