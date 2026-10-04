package dev.pramanquant.market;

import java.time.LocalDate;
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
}
