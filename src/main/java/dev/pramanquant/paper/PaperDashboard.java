package dev.pramanquant.paper;

import dev.pramanquant.json.Json;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read-only views of the paper accounts for the dashboard, as JSON. Nothing here changes or recalculates data. */
@Component
public class PaperDashboard {

    private final JdbcTemplate jdbc;

    PaperDashboard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every account, oldest first, with the day and time of its latest run. */
    public String accounts() {
        Json.Arr out = Json.arr();
        jdbc.query("""
                select a.name, a.variant, a.capital, a.broker, a.start_date, s.last_day, s.run_at
                from paper_account a left join paper_snapshot s on s.account = a.name
                order by a.created_at, a.name
                """, rs -> {
                    out.add(Json.obj().put("name", rs.getString(1)).put("variant", rs.getString(2))
                            .put("capital", rs.getBigDecimal(3)).put("broker", rs.getString(4))
                            .put("startDate", rs.getDate(5).toLocalDate())
                            .put("lastDay", rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate())
                            .put("runAt", rs.getObject(7, OffsetDateTime.class)));
                });
        return out.toString();
    }

    /** The account's snapshot from its latest run, if it has run since snapshots were introduced. */
    public Optional<String> snapshot(String account) {
        return jdbc.query("select snapshot::text from paper_snapshot where account = ?",
                (rs, i) -> rs.getString(1), account).stream().findFirst();
    }

    /**
     * Every daily run of the account, newest first. Only the first run of a day counts: {@code counted} is true for
     * it, and its {@code late} flag says whether its picks were written down in time to be evidence.
     */
    public String runs(String account) {
        Json.Arr out = Json.arr();
        jdbc.query("""
                select r.id, r.run_at, r.last_day, r.late, r.code_version,
                       r.id = (select min(x.id) from paper_run x where x.account = r.account and x.last_day = r.last_day),
                       (select count(*) from paper_pick p where p.account = r.account and p.signal_date = r.last_day)
                from paper_run r where r.account = ?
                order by r.id desc
                """, rs -> {
                    boolean counted = rs.getBoolean(6);
                    out.add(Json.obj().put("id", rs.getLong(1)).put("runAt", rs.getObject(2, OffsetDateTime.class))
                            .put("lastDay", rs.getDate(3).toLocalDate()).put("late", rs.getBoolean(4))
                            .put("codeVersion", rs.getString(5)).put("counted", counted)
                            .put("picksRecorded", counted ? rs.getLong(7) : 0L));
                }, account);
        return out.toString();
    }

    /** The printed report of one run. */
    public Optional<String> runReport(long id) {
        List<String> found = jdbc.query("select account, last_day, run_at, report from paper_run where id = ?",
                (rs, i) -> Json.obj().put("account", rs.getString(1)).put("lastDay", rs.getDate(2).toLocalDate())
                        .put("runAt", rs.getObject(3, OffsetDateTime.class)).put("report", rs.getString(4))
                        .toString(), id);
        return found.stream().findFirst();
    }

    /** Every pick ever written down for the account, newest first. */
    public String picks(String account) {
        Json.Arr out = Json.arr();
        jdbc.query("""
                select signal_date, symbol, quantity, entry_high, stop, target, hold_days, rule, issued_at
                from paper_pick where account = ? order by signal_date desc, symbol
                """, rs -> {
                    out.add(Json.obj().put("signalDate", rs.getDate(1).toLocalDate()).put("symbol", rs.getString(2))
                            .put("quantity", rs.getLong(3)).put("entryHigh", rs.getBigDecimal(4))
                            .put("stop", rs.getBigDecimal(5)).put("target", rs.getBigDecimal(6))
                            .put("holdDays", rs.getInt(7)).put("rule", rs.getString(8))
                            .put("issuedAt", rs.getObject(9, OffsetDateTime.class)));
                }, account);
        return out.toString();
    }
}
