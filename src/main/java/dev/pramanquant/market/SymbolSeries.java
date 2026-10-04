package dev.pramanquant.market;

import java.util.Arrays;

/**
 * Every daily EQ bar of one symbol, aligned to the trading calendar. Raw prices are kept exactly, in paise.
 * {@code factor} is the product of the confirmed split/bonus factors with an ex-date after the bar, so
 * raw(d) * factor(d) / factor(t) is the price on day d expressed in day t's shares (point-in-time adjusted).
 */
public final class SymbolSeries {

    final String symbol;
    final int[] cal;
    final int[] open;
    final int[] high;
    final int[] low;
    final int[] close;
    final long[] qty;
    final double[] value;
    final double[] factor;
    /** For each calendar day: index of the last bar on or before it, or -1. */
    final int[] lastBarUpTo;

    private SymbolSeries(String symbol, int calendarSize, int n, int[] cal, int[] open, int[] high, int[] low,
            int[] close, long[] qty, double[] value, double[] factor) {
        this.symbol = symbol;
        this.cal = Arrays.copyOf(cal, n);
        this.open = Arrays.copyOf(open, n);
        this.high = Arrays.copyOf(high, n);
        this.low = Arrays.copyOf(low, n);
        this.close = Arrays.copyOf(close, n);
        this.qty = Arrays.copyOf(qty, n);
        this.value = Arrays.copyOf(value, n);
        this.factor = Arrays.copyOf(factor, n);
        this.lastBarUpTo = new int[calendarSize];
        int b = -1;
        for (int c = 0; c < calendarSize; c++) {
            while (b + 1 < n && this.cal[b + 1] <= c) {
                b++;
            }
            lastBarUpTo[c] = b;
        }
    }

    public String symbol() {
        return symbol;
    }

    public int bars() {
        return cal.length;
    }

    /** Index of this symbol's bar on calendar day c, or -1 if it did not trade that day. */
    public int barOn(int c) {
        if (c < 0 || c >= lastBarUpTo.length) {
            return -1;
        }
        int b = lastBarUpTo[c];
        return b >= 0 && cal[b] == c ? b : -1;
    }

    /** Index of the last bar on or before calendar day c, or -1. */
    public int lastBarUpTo(int c) {
        if (c < 0) {
            return -1;
        }
        return lastBarUpTo[Math.min(c, lastBarUpTo.length - 1)];
    }

    public int calendarIndexOfBar(int bar) {
        return cal[bar];
    }

    public int openPaise(int bar) {
        return open[bar];
    }

    public int highPaise(int bar) {
        return high[bar];
    }

    public int lowPaise(int bar) {
        return low[bar];
    }

    public int closePaise(int bar) {
        return close[bar];
    }

    public double tradedValue(int bar) {
        return value[bar];
    }

    /**
     * This series as it was known at the close of calendar day c: bars after c removed. The factors are kept as
     * they are, so every point-in-time price is computed with exactly the same arithmetic as on the full data
     * (History only ever uses the ratio of two factors, and no public method exposes a factor itself).
     */
    SymbolSeries truncatedAt(int c) {
        int last = lastBarUpTo(c);
        Builder b = builder(symbol, c + 1);
        for (int i = 0; i <= last; i++) {
            b.bar(cal[i], open[i], high[i], low[i], close[i], qty[i], value[i], factor[i]);
        }
        return b.build();
    }

    public static Builder builder(String symbol, int calendarSize) {
        return new Builder(symbol, calendarSize);
    }

    /** Bars must be added in calendar order, at most one per day. */
    public static final class Builder {
        private final String symbol;
        private final int calendarSize;
        private int n;
        private int[] cal = new int[64];
        private int[] open = new int[64];
        private int[] high = new int[64];
        private int[] low = new int[64];
        private int[] close = new int[64];
        private long[] qty = new long[64];
        private double[] value = new double[64];
        private double[] factor = new double[64];

        private Builder(String symbol, int calendarSize) {
            this.symbol = symbol;
            this.calendarSize = calendarSize;
        }

        public Builder bar(int calendarIndex, int openPaise, int highPaise, int lowPaise, int closePaise, long quantity,
                double tradedValue, double adjustmentFactor) {
            if (calendarIndex < 0 || calendarIndex >= calendarSize) {
                throw new IllegalArgumentException(symbol + ": calendar index out of range " + calendarIndex);
            }
            if (n > 0 && calendarIndex <= cal[n - 1]) {
                throw new IllegalArgumentException(symbol + ": bars out of order at calendar index " + calendarIndex);
            }
            if (lowPaise <= 0 || highPaise < lowPaise || openPaise < lowPaise || openPaise > highPaise
                    || closePaise < lowPaise || closePaise > highPaise || !(adjustmentFactor > 0)) {
                throw new IllegalArgumentException(symbol + ": impossible bar at calendar index " + calendarIndex);
            }
            if (n == cal.length) {
                int m = n * 2;
                cal = Arrays.copyOf(cal, m);
                open = Arrays.copyOf(open, m);
                high = Arrays.copyOf(high, m);
                low = Arrays.copyOf(low, m);
                close = Arrays.copyOf(close, m);
                qty = Arrays.copyOf(qty, m);
                value = Arrays.copyOf(value, m);
                factor = Arrays.copyOf(factor, m);
            }
            cal[n] = calendarIndex;
            open[n] = openPaise;
            high[n] = highPaise;
            low[n] = lowPaise;
            close[n] = closePaise;
            qty[n] = quantity;
            value[n] = tradedValue;
            factor[n] = adjustmentFactor;
            n++;
            return this;
        }

        public SymbolSeries build() {
            return new SymbolSeries(symbol, calendarSize, n, cal, open, high, low, close, qty, value, factor);
        }
    }
}
