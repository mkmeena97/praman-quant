package dev.pramanquant.paper;

import dev.pramanquant.money.Money;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The paper accounts, the picks as issued (insert-only) and the stored daily reports. */
@Component
class PaperBook {

    private final JdbcTemplate jdbc;

    PaperBook(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<PaperAccount> account(String name) {
        return jdbc.query("select name, family, variant, params, capital, broker, start_date, code_version,"
                + " risk_version from paper_account where name = ?", (rs, i) -> new PaperAccount(rs.getString(1),
                rs.getString(2), rs.getString(3), rs.getString(4), Money.of(rs.getBigDecimal(5)), rs.getString(6),
                rs.getDate(7).toLocalDate(), rs.getString(8), rs.getInt(9)), name).stream().findFirst();
    }

    void open(PaperAccount a) {
        jdbc.update("insert into paper_account (name, family, variant, params, capital, broker, start_date,"
                + " code_version, risk_version) values (?, ?, ?, ?, ?, ?, ?, ?, ?)", a.name(), a.family(),
                a.variant(), a.params(), a.capital().amount(), a.broker(), a.startDate(), a.codeVersion(),
                a.riskVersion());
    }

    /** Writes the picks unless picks were already issued for that day: the first issue stands. */
    boolean issue(String account, LocalDate signalDate, List<IssuedPick> picks, String rule, String codeVersion) {
        if (alreadyIssued(account, signalDate)) {
            return false;
        }
        for (IssuedPick p : picks) {
            jdbc.update("insert into paper_pick (account, signal_date, symbol, quantity, entry_high, stop, target,"
                    + " hold_days, rule, code_version) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing",
                    account, signalDate, p.symbol(), p.quantity(), p.entryHigh().amount(), p.stop().amount(),
                    p.target().amount(), p.holdDays(), rule, codeVersion);
        }
        return true;
    }

    /** True if a report was already run for that day (picks, possibly none, were issued then). */
    boolean alreadyIssued(String account, LocalDate signalDate) {
        Integer n = jdbc.queryForObject("select count(*) from paper_run where account = ? and last_day = ?",
                Integer.class, account, signalDate);
        return n != null && n > 0;
    }

    List<IssuedPick> picks(String account) {
        return jdbc.query("select signal_date, symbol, quantity, entry_high, stop, target, hold_days from paper_pick"
                + " where account = ? order by signal_date, symbol", (rs, i) -> new IssuedPick(
                rs.getDate(1).toLocalDate(), rs.getString(2), rs.getLong(3), Money.of(rs.getBigDecimal(4)),
                Money.of(rs.getBigDecimal(5)), Money.of(rs.getBigDecimal(6)), rs.getInt(7)), account);
    }

    /** Days whose picks were written down before the next open (the first run of the day was not late). */
    Set<LocalDate> timelyDays(String account) {
        return new HashSet<>(jdbc.query("""
                select r.last_day from paper_run r
                where r.account = ? and r.id = (select min(id) from paper_run x
                                                where x.account = r.account and x.last_day = r.last_day)
                  and not r.late
                """, (rs, i) -> rs.getDate(1).toLocalDate(), account));
    }

    /** Replaces the account's dashboard snapshot with this run's. */
    void saveSnapshot(String account, LocalDate lastDay, String json) {
        jdbc.update("""
                insert into paper_snapshot (account, last_day, run_at, snapshot) values (?, ?, now(), cast(? as jsonb))
                on conflict (account) do update set last_day = excluded.last_day, run_at = excluded.run_at,
                                                    snapshot = excluded.snapshot
                """, account, lastDay, json);
    }

    void saveRun(String account, LocalDate lastDay, String codeVersion, String report, boolean late) {
        jdbc.update("insert into paper_run (account, last_day, code_version, report, late) values (?, ?, ?, ?, ?)",
                account, lastDay, codeVersion, report, late);
    }
}
