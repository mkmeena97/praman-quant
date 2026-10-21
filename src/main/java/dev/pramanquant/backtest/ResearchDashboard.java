package dev.pramanquant.backtest;

import dev.pramanquant.json.Json;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read-only views of past validations, backtests and data freshness for the dashboard, as JSON. */
@Component
public class ResearchDashboard {

    private final JdbcTemplate jdbc;

    ResearchDashboard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The newest trading day imported, and how many strategy variants have been tried in total. */
    public String dataStatus() {
        LocalDate last = jdbc.queryForObject("select max(trade_date) from import_file", LocalDate.class);
        Long variants = jdbc.queryForObject("select count(distinct family || variant) from strategy_variant",
                Long.class);
        Long days = jdbc.queryForObject("select count(*) from import_file", Long.class);
        return Json.obj().put("lastTradingDay", last).put("tradingDays", days).put("variantsTried", variants)
                .toString();
    }

    /** Every validation, newest first, without its report. */
    public String validations() {
        Json.Arr out = Json.arr();
        jdbc.query("select id, started_at, family, verdict, code_version from validation_run order by id desc",
                rs -> {
                    out.add(Json.obj().put("id", rs.getLong(1)).put("startedAt", rs.getObject(2, OffsetDateTime.class))
                            .put("family", rs.getString(3)).put("verdict", rs.getString(4))
                            .put("codeVersion", rs.getString(5)));
                });
        return out.toString();
    }

    public Optional<String> validation(long id) {
        return jdbc.query("select id, started_at, family, verdict, code_version, report from validation_run where id = ?",
                (rs, i) -> Json.obj().put("id", rs.getLong(1)).put("startedAt", rs.getObject(2, OffsetDateTime.class))
                        .put("family", rs.getString(3)).put("verdict", rs.getString(4))
                        .put("codeVersion", rs.getString(5)).put("report", rs.getString(6)).toString(), id)
                .stream().findFirst();
    }

    /** Every backtest run, newest first, with its headline numbers. */
    public String backtests() {
        Json.Arr out = Json.arr();
        jdbc.query("""
                select id, started_at, strategy, date_from, date_to, capital, total_return_pct, cagr_pct,
                       max_drawdown_pct, benchmark_return_pct, trades, win_rate_pct, profit_factor, charges, code_version
                from backtest_run order by id desc
                """, rs -> {
                    out.add(summary(rs));
                });
        return out.toString();
    }

    /** One backtest with its trades and its daily equity. */
    public Optional<String> backtest(long id) {
        var found = jdbc.query("""
                select id, started_at, strategy, date_from, date_to, capital, total_return_pct, cagr_pct,
                       max_drawdown_pct, benchmark_return_pct, trades, win_rate_pct, profit_factor, charges, code_version
                from backtest_run where id = ?
                """, (rs, i) -> summary(rs), id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Json.Arr trades = Json.arr();
        jdbc.query("""
                select symbol, signal_date, entry_date, entry_qty, entry_price, exit_date, exit_price, exit_reason,
                       days_held, buy_charges + sell_charges, net_pnl
                from backtest_trade where run_id = ? order by trade_no
                """, rs -> {
                    trades.add(Json.obj().put("symbol", rs.getString(1)).put("signalDate", rs.getDate(2).toLocalDate())
                            .put("entryDate", rs.getDate(3).toLocalDate()).put("quantity", rs.getLong(4))
                            .put("entryPrice", rs.getBigDecimal(5)).put("exitDate", rs.getDate(6).toLocalDate())
                            .put("exitPrice", rs.getBigDecimal(7))
                            .put("exitReason", rs.getString(8).toLowerCase().replace('_', ' '))
                            .put("daysHeld", rs.getInt(9)).put("charges", rs.getBigDecimal(10))
                            .put("netPnl", rs.getBigDecimal(11)));
                }, id);
        Json.Arr equity = Json.arr();
        jdbc.query("select trade_date, equity, positions from backtest_equity where run_id = ? order by trade_date",
                rs -> {
                    equity.add(Json.obj().put("date", rs.getDate(1).toLocalDate()).put("equity", rs.getBigDecimal(2))
                            .put("positions", rs.getInt(3)));
                }, id);
        return Optional.of(Json.obj().put("run", found.getFirst()).put("trades", trades).put("equity", equity)
                .toString());
    }

    private static Json.Obj summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return Json.obj().put("id", rs.getLong(1)).put("startedAt", rs.getObject(2, OffsetDateTime.class))
                .put("strategy", rs.getString(3)).put("from", rs.getDate(4).toLocalDate())
                .put("to", rs.getDate(5).toLocalDate()).put("capital", rs.getBigDecimal(6))
                .put("totalReturnPct", rs.getBigDecimal(7)).put("cagrPct", rs.getBigDecimal(8))
                .put("maxDrawdownPct", rs.getBigDecimal(9)).put("niftyReturnPct", rs.getBigDecimal(10))
                .put("trades", rs.getInt(11)).put("winRatePct", rs.getBigDecimal(12))
                .put("profitFactor", rs.getBigDecimal(13)).put("charges", rs.getBigDecimal(14))
                .put("codeVersion", rs.getString(15));
    }
}
