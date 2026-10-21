package dev.pramanquant.market;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The market as known at the close of one trading day. Every method answers from data dated on or before that
 * day; nothing here can reach a later day.
 */
public final class MarketView {

    private final MarketData data;
    private final int today;

    MarketView(MarketData data, int today) {
        if (today < 0 || today >= data.calendar().size()) {
            throw new IllegalArgumentException("no such trading day: " + today);
        }
        this.data = data;
        this.today = today;
    }

    /** Today's position in the trading calendar. */
    public int dayIndex() {
        return today;
    }

    public LocalDate date() {
        return data.calendar().day(today);
    }

    /** The trading day before this one, or null on the first day. */
    public LocalDate previousTradingDate() {
        return today == 0 ? null : data.calendar().day(today - 1);
    }

    /** True on the first trading day of a calendar month. */
    public boolean firstTradingDayOfMonth() {
        LocalDate prev = previousTradingDate();
        return prev == null || prev.getMonthValue() != date().getMonthValue();
    }

    /** Nifty 50 closes up to and including today (days without a close left out), oldest first. */
    public double[] niftyCloses() {
        return data.niftyUpTo(today);
    }

    /** Percentage of this month's universe stocks closing above their 200-day average today (NaN if unknown). */
    public double breadthPct() {
        return data.breadthPct(today);
    }

    /** This month's tradable universe. */
    public Set<String> universe() {
        return data.universe(today);
    }

    /** The symbol's bars up to and including today, or empty if it has none yet. */
    public Optional<History> history(String symbol) {
        SymbolSeries s = data.series(symbol);
        if (s == null) {
            return Optional.empty();
        }
        int last = s.lastBarUpTo(today);
        return last < 0 ? Optional.empty() : Optional.of(new History(s, last + 1, today, data.calendar()));
    }

    /** True if a demerger, scheme, capital reduction or delisting known today has its ex-date after today and
     * within the given number of trading days. */
    public boolean exitEventWithin(String symbol, int tradingDays) {
        for (MarketData.ExitEvent e : data.exitEvents(symbol)) {
            if (e.knownDay() <= today && e.exDay() > today && e.exDay() <= today + tradingDays) {
                return true;
            }
        }
        return false;
    }

    /**
     * Results events whose first tradable session was {@code sessionsAgo} trading days before today (0 = today).
     */
    public List<MarketData.ResultsEvent> resultsFirstTradedSessionsAgo(int sessionsAgo) {
        if (sessionsAgo < 0) {
            throw new IllegalArgumentException("cannot look at results that are not public yet");
        }
        return today - sessionsAgo < 0 ? List.of() : data.resultsWithFirstSession(today - sessionsAgo);
    }

    /**
     * The symbol's close on an earlier (or today's) calendar day, adjusted to today's share count like everything a
     * History returns; NaN if it did not trade that day. Asking for a later day is an error.
     */
    public double closeOn(String symbol, int calendarDay) {
        if (calendarDay > today) {
            throw new IndexOutOfBoundsException("day " + calendarDay + " is after today (" + today + ")");
        }
        SymbolSeries s = data.series(symbol);
        if (s == null || calendarDay < 0) {
            return Double.NaN;
        }
        int b = s.barOn(calendarDay);
        return b < 0 ? Double.NaN : history(symbol).map(h -> h.close(b)).orElse(Double.NaN);
    }
}
