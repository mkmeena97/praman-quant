package dev.pramanquant.market;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Everything the backtest knows about the market, for the whole period. Only the engine holds this; strategies
 * get a {@link MarketView} for one day. Corporate events carry the day they became known, so the engine can act
 * on them only from that day.
 */
public final class MarketData {

    /** A confirmed split, bonus or consolidation: shares held are divided by the factor on the ex-date. */
    public record Split(String symbol, int exDay, BigDecimal factor) {}

    /** A cash dividend with a known amount per share, paid to holders on the ex-date. */
    public record Dividend(String symbol, int exDay, BigDecimal perShare) {}

    /**
     * A demerger, scheme, capital reduction or delisting. Prices are not adjusted for these, so a position is
     * sold before the ex-date once the event is known.
     */
    public record ExitEvent(String symbol, int exDay, int knownDay, String kind) {}

    /** The same shares trading under a new symbol from {@code day}. */
    public record Rename(String from, String to, int day) {}

    /**
     * A company's quarterly results became public. {@code firstSession}: the first trading day whose 9:15 open came
     * after the publication (the earliest anyone could act); {@code lastCloseBefore}: the last trading day whose
     * close came before it. The event exists in the data only from {@code firstSession} on.
     */
    public record ResultsEvent(String symbol, int firstSession, int lastCloseBefore) {

        public ResultsEvent {
            if (lastCloseBefore >= firstSession || lastCloseBefore < 0) {
                throw new IllegalArgumentException("results event for " + symbol + ": last close before ("
                        + lastCloseBefore + ") must be before the first session (" + firstSession + ")");
            }
        }
    }

    private final TradingCalendar calendar;
    private final Map<String, SymbolSeries> series;
    private final NavigableMap<Integer, Set<String>> universeByStartDay;
    private final Map<Integer, List<Split>> splitsByDay = new HashMap<>();
    private final Map<Integer, List<Dividend>> dividendsByDay = new HashMap<>();
    private final Map<String, List<ExitEvent>> exitEventsBySymbol = new HashMap<>();
    private final Map<Integer, List<Rename>> renamesByDay = new HashMap<>();
    private final Map<Integer, List<ResultsEvent>> resultsByFirstSession = new HashMap<>();
    /** Nifty 50 close on each calendar day, NaN where there is none. */
    private final double[] nifty;

    public MarketData(TradingCalendar calendar, Map<String, SymbolSeries> series,
            Map<Integer, ? extends Set<String>> universeByStartDay, List<Split> splits, List<Dividend> dividends,
            List<ExitEvent> exitEvents, List<Rename> renames) {
        this(calendar, series, universeByStartDay, splits, dividends, exitEvents, renames, null);
    }

    /** @param nifty Nifty 50 close per calendar day (NaN where missing), or null if not loaded */
    public MarketData(TradingCalendar calendar, Map<String, SymbolSeries> series,
            Map<Integer, ? extends Set<String>> universeByStartDay, List<Split> splits, List<Dividend> dividends,
            List<ExitEvent> exitEvents, List<Rename> renames, double[] nifty) {
        this(calendar, series, universeByStartDay, splits, dividends, exitEvents, renames, nifty, List.of());
    }

    /** @param results quarterly results publications, mapped to trading days */
    public MarketData(TradingCalendar calendar, Map<String, SymbolSeries> series,
            Map<Integer, ? extends Set<String>> universeByStartDay, List<Split> splits, List<Dividend> dividends,
            List<ExitEvent> exitEvents, List<Rename> renames, double[] nifty, List<ResultsEvent> results) {
        this.nifty = nanArray(calendar.size());
        if (nifty != null) {
            System.arraycopy(nifty, 0, this.nifty, 0, Math.min(nifty.length, calendar.size()));
        }
        this.calendar = calendar;
        this.series = Map.copyOf(series);
        TreeMap<Integer, Set<String>> u = new TreeMap<>();
        universeByStartDay.forEach((day, members) -> u.put(day, Collections.unmodifiableSet(new TreeSet<>(members))));
        this.universeByStartDay = Collections.unmodifiableNavigableMap(u);
        splits.forEach(s -> splitsByDay.computeIfAbsent(s.exDay(), k -> new ArrayList<>()).add(s));
        dividends.forEach(d -> dividendsByDay.computeIfAbsent(d.exDay(), k -> new ArrayList<>()).add(d));
        exitEvents.forEach(e -> exitEventsBySymbol.computeIfAbsent(e.symbol(), k -> new ArrayList<>()).add(e));
        renames.forEach(r -> renamesByDay.computeIfAbsent(r.day(), k -> new ArrayList<>()).add(r));
        results.forEach(r -> resultsByFirstSession.computeIfAbsent(r.firstSession(), k -> new ArrayList<>()).add(r));
    }

    /** A copy with these results events added (used by the loader and by tests). */
    public MarketData withResultsEvents(List<ResultsEvent> results) {
        List<ResultsEvent> all = new ArrayList<>(results);
        resultsByFirstSession.values().forEach(all::addAll);
        return new MarketData(calendar, series, universeByStartDay, flat(splitsByDay), flat(dividendsByDay),
                flatSymbols(exitEventsBySymbol), flat(renamesByDay), nifty, all);
    }

    private static <T> List<T> flat(Map<Integer, List<T>> m) {
        List<T> out = new ArrayList<>();
        new TreeMap<>(m).values().forEach(out::addAll);
        return out;
    }

    private static <T> List<T> flatSymbols(Map<String, List<T>> m) {
        List<T> out = new ArrayList<>();
        new TreeMap<>(m).values().forEach(out::addAll);
        return out;
    }

    /** Results events whose first tradable session is calendar day c. */
    public List<ResultsEvent> resultsWithFirstSession(int c) {
        return resultsByFirstSession.getOrDefault(c, List.of());
    }

    public TradingCalendar calendar() {
        return calendar;
    }

    /** The series for a symbol, or null if it never traded in EQ. */
    public SymbolSeries series(String symbol) {
        return series.get(symbol);
    }

    /** Universe members on calendar day c (the latest monthly list starting on or before c); empty before the first. */
    public Set<String> universe(int c) {
        var e = universeByStartDay.floorEntry(c);
        return e == null ? Set.of() : e.getValue();
    }

    public List<Split> splitsOn(int c) {
        return splitsByDay.getOrDefault(c, List.of());
    }

    public List<Dividend> dividendsOn(int c) {
        return dividendsByDay.getOrDefault(c, List.of());
    }

    public List<Rename> renamesOn(int c) {
        return renamesByDay.getOrDefault(c, List.of());
    }

    public List<ExitEvent> exitEvents(String symbol) {
        return exitEventsBySymbol.getOrDefault(symbol, List.of());
    }

    /**
     * The market as it was known at the close of calendar day c: nothing dated later exists in the copy. Bars,
     * universe lists, splits, dividends and renames after c are dropped; a demerger or delisting is kept only if
     * it had been announced by c (its ex-date may be later, as it was then). Used to catch strategies that look
     * ahead: their signals on day c must be the same on this copy as on the full data.
     */
    public MarketData truncatedAt(int c) {
        if (c < 0 || c >= calendar.size()) {
            throw new IllegalArgumentException("no such trading day: " + c);
        }
        Map<String, SymbolSeries> cut = new HashMap<>();
        series.forEach((sym, s) -> {
            if (s.lastBarUpTo(c) >= 0) {
                cut.put(sym, s.truncatedAt(c));
            }
        });
        Map<Integer, Set<String>> u = new HashMap<>(universeByStartDay.headMap(c, true));
        List<Split> sp = new ArrayList<>();
        splitsByDay.forEach((d, l) -> {
            if (d <= c) {
                sp.addAll(l);
            }
        });
        List<Dividend> dv = new ArrayList<>();
        dividendsByDay.forEach((d, l) -> {
            if (d <= c) {
                dv.addAll(l);
            }
        });
        List<ExitEvent> ev = new ArrayList<>();
        exitEventsBySymbol.values().forEach(l -> l.stream().filter(e -> e.knownDay() <= c).forEach(ev::add));
        List<Rename> rn = new ArrayList<>();
        renamesByDay.forEach((d, l) -> {
            if (d <= c) {
                rn.addAll(l);
            }
        });
        List<ResultsEvent> rs = new ArrayList<>();
        resultsByFirstSession.forEach((d, l) -> {
            if (d <= c) {
                rs.addAll(l);
            }
        });
        return new MarketData(calendar.first(c + 1), cut, u, sp, dv, ev, rn, java.util.Arrays.copyOf(nifty, c + 1),
                rs);
    }

    /** Nifty 50 closes from day 0 to day c inclusive, days without a close left out. */
    double[] niftyUpTo(int c) {
        return java.util.Arrays.stream(nifty, 0, c + 1).filter(x -> !Double.isNaN(x)).toArray();
    }

    private static double[] nanArray(int n) {
        double[] a = new double[n];
        java.util.Arrays.fill(a, Double.NaN);
        return a;
    }

    private double[] breadth;

    /**
     * Market breadth at the close of calendar day c: the percentage of that month's universe stocks that traded
     * that day and have 200 bars, whose close is above their own 200-day average (split-adjusted). NaN if no
     * stock qualifies. Uses only bars up to day c. Worked out once for all days on first use.
     */
    public synchronized double breadthPct(int c) {
        if (breadth == null) {
            int n = calendar.size();
            int[] above = new int[n];
            int[] counted = new int[n];
            for (SymbolSeries s : series.values()) {
                double sum = 0;
                for (int b = 0; b < s.bars(); b++) {
                    sum += s.close[b] * s.factor[b];
                    if (b >= BREADTH_DAYS) {
                        sum -= s.close[b - BREADTH_DAYS] * s.factor[b - BREADTH_DAYS];
                    }
                    if (b < BREADTH_DAYS - 1) {
                        continue;
                    }
                    int day = s.cal[b];
                    if (!universe(day).contains(s.symbol())) {
                        continue;
                    }
                    counted[day]++;
                    if (s.close[b] * s.factor[b] > sum / BREADTH_DAYS) {
                        above[day]++;
                    }
                }
            }
            double[] out = new double[n];
            for (int d = 0; d < n; d++) {
                out[d] = counted[d] == 0 ? Double.NaN : 100.0 * above[d] / counted[d];
            }
            breadth = out;
        }
        return c < 0 || c >= breadth.length ? Double.NaN : breadth[c];
    }

    static final int BREADTH_DAYS = 200;

    /** The point-in-time view at the close of calendar day c. */
    public MarketView viewAt(int c) {
        return new MarketView(this, c);
    }
}
