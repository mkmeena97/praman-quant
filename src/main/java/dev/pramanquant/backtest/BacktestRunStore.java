package dev.pramanquant.backtest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Saves backtest runs, and finds an earlier run with exactly the same inputs to compare results with. */
@Repository
class BacktestRunStore {

    /** What went into a run. Two runs with equal inputs must produce the same result hash. */
    record Inputs(String strategy, LocalDate from, LocalDate to, BigDecimal capital, String codeVersion,
            String configVersions, String configHash, LocalDate dataLastDay, String dataFingerprint) {}

    /** An earlier run with the same inputs. */
    record Earlier(long id, String resultHash) {}

    private final JdbcTemplate jdbc;

    BacktestRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * SHA-256 over the imported price, PR and index files, the confirmed split/bonus events, hand-added
     * corporate actions and the universe: any change to the data the engine reads changes the fingerprint.
     */
    String dataFingerprint() {
        String parts = jdbc.queryForObject("""
                select concat_ws('|',
                    (select md5(string_agg(sha256, ',' order by trade_date)) from import_file),
                    (select md5(string_agg(sha256, ',' order by file_date)) from pr_file),
                    (select md5(string_agg(sha256, ',' order by trade_date)) from index_file),
                    (select md5(string_agg(symbol || ex_date || factor || status, ',' order by symbol, ex_date))
                       from adj_event),
                    (select md5(string_agg(symbol || ex_date || purpose, ',' order by symbol, ex_date, purpose))
                       from corp_action where source = 'MANUAL'),
                    (select md5(string_agg(effective_from || symbol, ',' order by effective_from, symbol))
                       from universe_member))
                """, String.class);
        return sha256(parts == null ? "" : parts);
    }

    Earlier earlierWithSameInputs(Inputs in) {
        List<Earlier> found = jdbc.query("""
                select id, result_hash from backtest_run
                where strategy = ? and date_from = ? and date_to = ? and capital = ? and code_version = ?
                  and config_hash = ? and data_fingerprint = ?
                order by id desc limit 1
                """, (rs, i) -> new Earlier(rs.getLong(1), rs.getString(2)), in.strategy(), Date.valueOf(in.from()),
                Date.valueOf(in.to()), in.capital(), in.codeVersion(), in.configHash(), in.dataFingerprint());
        return found.isEmpty() ? null : found.get(0);
    }

    @Transactional
    long save(Inputs in, BacktestMetrics m, BacktestResult r, String resultHash) {
        Long id = jdbc.queryForObject("""
                insert into backtest_run (strategy, date_from, date_to, capital, code_version, config_versions,
                    config_hash, data_last_day, data_fingerprint, result_hash, final_equity, total_return_pct,
                    cagr_pct, max_drawdown_pct, benchmark_return_pct, trades, win_rate_pct, profit_factor,
                    before_charges, charges)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class, in.strategy(), Date.valueOf(in.from()), Date.valueOf(in.to()), in.capital(),
                in.codeVersion(), in.configVersions(), in.configHash(), Date.valueOf(in.dataLastDay()),
                in.dataFingerprint(), resultHash, m.end().amount(), pct(m.totalReturnPct()), pct(m.cagrPct()),
                pct(m.maxDrawdownPct()), m.benchmarkReturnPct() == null ? null : pct(m.benchmarkReturnPct()),
                m.closedTrades() + m.openTrades(), m.winRatePct() == null ? null : pct(m.winRatePct()),
                m.profitFactor(), m.beforeCharges().amount(), m.charges().amount());
        List<Trade> trades = r.trades();
        List<Integer> numbers = java.util.stream.IntStream.range(0, trades.size()).boxed().toList();
        jdbc.batchUpdate("""
                insert into backtest_trade (run_id, trade_no, symbol, rule, signal_date, entry_date, entry_qty,
                    entry_price, buy_charges, stop, target, exit_date, exit_qty, exit_price, sell_charges, dividends,
                    exit_reason, days_held, net_pnl)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, numbers, 500, (ps, n) -> {
                    Trade t = trades.get(n);
                    int i = 1;
                    ps.setLong(i++, id);
                    ps.setInt(i++, n + 1);
                    ps.setString(i++, t.symbol());
                    ps.setString(i++, t.plan().rule());
                    ps.setDate(i++, Date.valueOf(t.plan().signalDate()));
                    ps.setDate(i++, Date.valueOf(t.entryDate()));
                    ps.setLong(i++, t.entryQuantity());
                    ps.setBigDecimal(i++, t.entryPrice().amount());
                    ps.setBigDecimal(i++, t.buyCharges().amount());
                    ps.setBigDecimal(i++, t.plan().stop().amount());
                    ps.setBigDecimal(i++, t.plan().target().amount());
                    ps.setDate(i++, Date.valueOf(t.exitDate()));
                    ps.setLong(i++, t.exitQuantity());
                    ps.setBigDecimal(i++, t.exitPrice().amount());
                    ps.setBigDecimal(i++, t.sellCharges().amount());
                    ps.setBigDecimal(i++, t.dividends().amount());
                    ps.setString(i++, t.exitReason().name());
                    ps.setInt(i++, t.daysHeld());
                    ps.setBigDecimal(i, t.netPnl().amount());
                });
        jdbc.batchUpdate("""
                insert into backtest_equity (run_id, trade_date, cash, holdings, equity, positions)
                values (?, ?, ?, ?, ?, ?)
                """, r.equity(), 1000, (ps, e) -> {
                    ps.setLong(1, id);
                    ps.setDate(2, Date.valueOf(e.date()));
                    ps.setBigDecimal(3, e.cash().amount());
                    ps.setBigDecimal(4, e.holdings().amount());
                    ps.setBigDecimal(5, e.equity().amount());
                    ps.setInt(6, e.positions());
                });
        return id;
    }

    private static BigDecimal pct(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
