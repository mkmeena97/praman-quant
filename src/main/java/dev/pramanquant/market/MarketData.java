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

    private final TradingCalendar calendar;
    private final Map<String, SymbolSeries> series;
    private final NavigableMap<Integer, Set<String>> universeByStartDay;
    private final Map<Integer, List<Split>> splitsByDay = new HashMap<>();
    private final Map<Integer, List<Dividend>> dividendsByDay = new HashMap<>();
    private final Map<String, List<ExitEvent>> exitEventsBySymbol = new HashMap<>();
    private final Map<Integer, List<Rename>> renamesByDay = new HashMap<>();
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
        return new MarketData(calendar.first(c + 1), cut, u, sp, dv, ev, rn, java.util.Arrays.copyOf(nifty, c + 1));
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

    /** The point-in-time view at the close of calendar day c. */
    public MarketView viewAt(int c) {
        return new MarketView(this, c);
    }
}
