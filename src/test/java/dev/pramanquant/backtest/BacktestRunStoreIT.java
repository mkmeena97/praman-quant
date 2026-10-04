package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class BacktestRunStoreIT {

    @Autowired BacktestRunStore store;
    @Autowired JdbcTemplate jdbc;

    static final LocalDate D1 = LocalDate.of(2024, 1, 1);
    static final LocalDate D2 = LocalDate.of(2024, 1, 2);

    static BacktestResult result() {
        TradePlan plan = new TradePlan("ABC", Horizon.SWING, "test", D1, Money.of("100"), Money.of("99"),
                Money.of("101"), Money.of("95"), Money.of("110"), 10, new BigDecimal("2"));
        Trade t = new Trade(plan, D2, 10, Money.of("100.10"), Money.of("24.79"), D2, 10, Money.of("109.89"),
                Money.of("48.24"), Money.ZERO, ExitReason.TARGET, 1, Money.of("24.87"), Money.of("100"), Money.of("110"));
        return new BacktestResult(List.of(t), List.of(
                new EquityPoint(D1, Money.of("50000"), Money.ZERO, Money.of("50000"), 0),
                new EquityPoint(D2, Money.of("50024.87"), Money.ZERO, Money.of("50024.87"), 0)), Map.of(), 1);
    }

    @Test
    void savesARunAndFindsItAgainForTheSameInputs() {
        jdbc.update("delete from backtest_run");
        BacktestResult r = result();
        BacktestSettings settings = new BacktestSettings(D1, D2, Money.of("50000"));
        BacktestMetrics m = BacktestMetrics.of(settings, r, new TreeMap<>());
        var in = new BacktestRunStore.Inputs("test", D1, D2, new BigDecimal("50000.00"), "abc1234",
                "costs 2, plans 1, risk 2, universe 1", "c".repeat(64), D2, store.dataFingerprint());
        assertThat(in.dataFingerprint()).hasSize(64);
        assertThat(store.earlierWithSameInputs(in)).isNull();

        String hash = BacktestRecords.resultHash(r);
        long id = store.save(in, m, r, hash);

        assertThat(store.earlierWithSameInputs(in)).isEqualTo(new BacktestRunStore.Earlier(id, hash));
        assertThat(jdbc.queryForObject("select net_pnl from backtest_trade where run_id = ? and trade_no = 1",
                BigDecimal.class, id)).isEqualByComparingTo("24.87");
        assertThat(jdbc.queryForObject("select count(*) from backtest_equity where run_id = ?", Integer.class, id))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select profit_factor from backtest_run where id = ?", BigDecimal.class, id))
                .isNull();  // no losing trade
        // a different code version is a different input
        var other = new BacktestRunStore.Inputs("test", D1, D2, new BigDecimal("50000.00"), "def5678",
                in.configVersions(), in.configHash(), D2, in.dataFingerprint());
        assertThat(store.earlierWithSameInputs(other)).isNull();
    }
}
