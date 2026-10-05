package dev.pramanquant.market;

import java.math.BigDecimal;
import java.sql.Array;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Builds {@link MarketData} from the database: the trading calendar, the monthly universe, EQ bars (raw prices
 * with the split/bonus factor), confirmed splits and bonuses, dividends with an amount, the corporate events a
 * position must avoid, and symbol renames. Only symbols that were ever in the universe are loaded (plus the new
 * names of renamed ones), which keeps memory to a few hundred MB.
 */
@Service
public class MarketDataLoader {

    private static final Logger log = LoggerFactory.getLogger(MarketDataLoader.class);

    private final JdbcTemplate jdbc;

    /**
     * Each company's first results publication of a quarter (the results list, or an announcement about results),
     * with no other results publication of that company in the 45 days before. Same definition as the event study
     * (scripts/sql/event-results-surprise.sql).
     */
    static final String RESULTS_SQL = """
            with pubs as (
                select symbol, published_at from filing_announcement
                where published_at is not null and symbol is not null
                  and (category in ('Financial Result Updates', 'Integrated Filing- Financial')
                       or (category = 'Outcome of Board Meeting' and subject ilike '%result%'))
                union all
                select symbol, published_at from filing_result where published_at is not null and symbol is not null)
            select distinct p.symbol, p.published_at from pubs p
            where not exists (select 1 from pubs q where q.symbol = p.symbol and q.published_at < p.published_at
                                and q.published_at >= p.published_at - interval '45 days')
            order by 2, 1
            """;

    public MarketDataLoader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public MarketData load() {
        List<LocalDate> days = jdbc.query("select trade_date from import_file order by trade_date",
                (rs, i) -> rs.getDate(1).toLocalDate());
        if (days.isEmpty()) {
            throw new IllegalStateException("no price data imported yet");
        }
        TradingCalendar calendar = new TradingCalendar(days);

        Map<Integer, Set<String>> universe = new HashMap<>();
        jdbc.query("select effective_from, symbol from universe_member", rs -> {
            int day = calendar.ceilingIndex(rs.getDate(1).toLocalDate());
            universe.computeIfAbsent(day, k -> new TreeSet<>()).add(rs.getString(2));
        });
        if (universe.isEmpty()) {
            throw new IllegalStateException("no universe built yet");
        }

        List<MarketData.Rename> renames = renames(calendar);
        Set<String> symbols = new TreeSet<>();
        universe.values().forEach(symbols::addAll);
        boolean grew = true;
        while (grew) {  // a renamed stock may be renamed again
            grew = false;
            for (MarketData.Rename r : renames) {
                if (symbols.contains(r.from()) && symbols.add(r.to())) {
                    grew = true;
                }
            }
        }
        List<MarketData.Rename> relevant = renames.stream().filter(r -> symbols.contains(r.from())).toList();

        Map<String, SymbolSeries> series = bars(calendar, symbols);

        List<MarketData.Split> splits = new ArrayList<>();
        jdbc.query("select symbol, ex_date, factor from adj_event where status = 'CONFIRMED' order by ex_date, symbol",
                rs -> {
                    int day = calendar.ceilingIndex(rs.getDate(2).toLocalDate());
                    if (day < calendar.size() && symbols.contains(rs.getString(1))) {
                        splits.add(new MarketData.Split(rs.getString(1), day, rs.getBigDecimal(3)));
                    }
                });

        // The same dividend is sometimes listed under two wordings; distinct (label, amount) counts it once.
        List<MarketData.Dividend> dividends = new ArrayList<>();
        jdbc.query("""
                select symbol, ex_date, sum(amount) from (
                    select distinct ca.symbol, ca.ex_date, p.label, p.amount
                    from corp_action_live ca join corp_action_part p using (symbol, series, ex_date, purpose)
                    where ca.series = 'EQ' and not ca.withdrawn and p.kind = 'DIVIDEND' and p.amount > 0) d
                group by symbol, ex_date order by ex_date, symbol
                """, rs -> {
                    int day = calendar.ceilingIndex(rs.getDate(2).toLocalDate());
                    if (day < calendar.size() && symbols.contains(rs.getString(1))) {
                        dividends.add(new MarketData.Dividend(rs.getString(1), day, rs.getBigDecimal(3)));
                    }
                });

        List<MarketData.ExitEvent> events = new ArrayList<>();
        jdbc.query("""
                select ca.symbol, ca.ex_date, min(ca.first_seen), string_agg(distinct p.kind, ',')
                from corp_action_live ca join corp_action_part p using (symbol, series, ex_date, purpose)
                where ca.series = 'EQ' and not ca.withdrawn
                  and p.kind in ('DEMERGER', 'SCHEME', 'CAPITAL_REDUCTION', 'DELISTING')
                group by ca.symbol, ca.ex_date order by ca.ex_date, ca.symbol
                """, rs -> {
                    int day = calendar.ceilingIndex(rs.getDate(2).toLocalDate());
                    if (day < calendar.size() && symbols.contains(rs.getString(1))) {
                        int known = calendar.ceilingIndex(rs.getDate(3).toLocalDate());
                        events.add(new MarketData.ExitEvent(rs.getString(1), day, known, rs.getString(4)));
                    }
                });

        List<MarketData.ResultsEvent> results = new ArrayList<>();
        jdbc.query(RESULTS_SQL, rs -> {
            String symbol = rs.getString(1);
            if (!symbols.contains(symbol)) {
                return;
            }
            java.time.LocalDateTime t = rs.getObject(2, java.time.LocalDateTime.class);
            int first = calendar.firstOpenAfter(t);
            int before = calendar.lastCloseBefore(t);
            if (first < calendar.size() && before >= 0) {
                results.add(new MarketData.ResultsEvent(symbol, first, before));
            }
        });
        log.info("Market data: {} quarterly results publications for universe stocks", results.size());

        log.info("Market data loaded: {} trading days ({} to {}), {} symbols, {} universe months, {} splits/bonuses, "
                        + "{} dividends, {} demergers/schemes/delistings, {} renames",
                calendar.size(), days.get(0), days.get(days.size() - 1), series.size(), universe.size(), splits.size(),
                dividends.size(), events.size(), relevant.size());
        double[] nifty = new double[calendar.size()];
        java.util.Arrays.fill(nifty, Double.NaN);
        indexCloses("Nifty 50").forEach((d, close) -> {
            int i = calendar.indexOf(d);
            if (i >= 0) {
                nifty[i] = close.doubleValue();
            }
        });
        return new MarketData(calendar, series, universe, splits, dividends, events, relevant, nifty, results);
    }

    /** Closing values of an NSE index (e.g. "Nifty 50") by date, for benchmarks. */
    public java.util.NavigableMap<LocalDate, BigDecimal> indexCloses(String indexName) {
        java.util.TreeMap<LocalDate, BigDecimal> out = new java.util.TreeMap<>();
        jdbc.query("select trade_date, close from index_daily where lower(index_name) = lower(?) order by trade_date",
                rs -> {
                    out.put(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2));
                }, indexName);
        return out;
    }

    /**
     * A symbol whose last EQ bar is followed within 10 days by another symbol's first EQ bar with the same ISIN
     * is the same company under a new name.
     */
    private List<MarketData.Rename> renames(TradingCalendar calendar) {
        return jdbc.query("""
                with spans as (
                    select symbol, min(trade_date) as first_day, max(trade_date) as last_day
                    from price_raw where series = 'EQ' group by symbol)
                select a.symbol, b.symbol, b.first_day
                from spans a
                join spans b on b.first_day > a.last_day and b.first_day <= a.last_day + 10 and b.symbol <> a.symbol
                join price_raw ra on ra.symbol = a.symbol and ra.trade_date = a.last_day and ra.series = 'EQ'
                join price_raw rb on rb.symbol = b.symbol and rb.trade_date = b.first_day and rb.series = 'EQ'
                where ra.isin is not null and ra.isin = rb.isin
                order by b.first_day
                """, (rs, i) -> new MarketData.Rename(rs.getString(1), rs.getString(2),
                        calendar.ceilingIndex(rs.getDate(3).toLocalDate())));
    }

    private Map<String, SymbolSeries> bars(TradingCalendar calendar, Set<String> symbols) {
        Map<String, SymbolSeries.Builder> builders = new HashMap<>();
        Set<String> badBars = new HashSet<>();
        int[] skipped = {0};
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    select r.symbol, r.trade_date, r.open, r.high, r.low, r.close, r.traded_qty, r.traded_value, a.factor
                    from price_raw r join price_adj a on a.symbol = r.symbol and a.trade_date = r.trade_date
                    where r.series = 'EQ' and r.symbol = any(?)
                    order by r.symbol, r.trade_date
                    """);
            Array arr = con.createArrayOf("text", symbols.toArray());
            ps.setArray(1, arr);
            ps.setFetchSize(10_000);
            return ps;
        }, rs -> {
            String symbol = rs.getString(1);
            int day = calendar.indexOf(rs.getDate(2).toLocalDate());
            try {
                builders.computeIfAbsent(symbol, s -> SymbolSeries.builder(s, calendar.size())).bar(day,
                        paise(rs.getBigDecimal(3)), paise(rs.getBigDecimal(4)), paise(rs.getBigDecimal(5)),
                        paise(rs.getBigDecimal(6)), rs.getLong(7), rs.getDouble(8), rs.getDouble(9));
            } catch (IllegalArgumentException e) {
                skipped[0]++;  // an impossible bar (zero price, close outside the range): the stock is not traded that day
                badBars.add(symbol);
            }
        });
        if (skipped[0] > 0) {
            log.warn("Skipped {} impossible bars in {} symbols (treated as days without trading), e.g. {}", skipped[0],
                    badBars.size(), badBars.stream().sorted().limit(10).toList());
        }
        Map<String, SymbolSeries> out = new HashMap<>();
        builders.forEach((s, b) -> out.put(s, b.build()));
        return out;
    }

    private static int paise(BigDecimal rupees) {
        return rupees.movePointRight(2).intValueExact();
    }
}
