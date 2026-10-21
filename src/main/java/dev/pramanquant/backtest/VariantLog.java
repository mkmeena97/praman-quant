package dev.pramanquant.backtest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Validation runs and the never-pruned log of every strategy variant tried. */
@Repository
class VariantLog {

    private final JdbcTemplate jdbc;

    VariantLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long startValidation(String family, String codeVersion, String configHash, String dataFingerprint) {
        return jdbc.queryForObject("""
                insert into validation_run (family, code_version, config_hash, data_fingerprint, verdict, report)
                values (?, ?, ?, ?, 'RUNNING', '') returning id
                """, Long.class, family, codeVersion, configHash, dataFingerprint);
    }

    void finishValidation(long id, String verdict, String report) {
        jdbc.update("update validation_run set verdict = ?, report = ? where id = ?", verdict, report, id);
    }

    /**
     * @param ruleSet appended to the variant's name ("" for none): the same rule under other portfolio rules is
     *     another trial, so it is counted separately by {@link #distinctVariants}
     */
    void log(long validationId, Validation.Run r, String ruleSet) {
        BacktestMetrics m = r.metrics();
        jdbc.update("""
                insert into strategy_variant (validation_id, family, variant, purpose, date_from, date_to, trades,
                    total_return_pct, sharpe, daily_sharpe, profit_factor)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, validationId, r.variant().family(), r.variant().id() + ruleSet, r.purpose(), Date.valueOf(r.from()),
                Date.valueOf(r.to()), m.closedTrades(), round(m.totalReturnPct(), 2), round(r.sharpe(), 4),
                round(r.dailySharpe(), 6), m.profitFactor());
    }

    /** Distinct variants of a family ever tried: the number of trials the deflated Sharpe ratio allows for. */
    int distinctVariants(String family) {
        Integer n = jdbc.queryForObject("select count(distinct variant) from strategy_variant where family = ?",
                Integer.class, family);
        return n == null ? 0 : n;
    }

    private static BigDecimal round(double v, int scale) {
        return Double.isNaN(v) || Double.isInfinite(v) ? null : BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }
}
