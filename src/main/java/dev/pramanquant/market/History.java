package dev.pramanquant.market;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One symbol's bars up to the view's day, oldest first (index 0) to the latest (size() - 1). Prices are
 * point-in-time adjusted: earlier bars are restated in the latest bar's shares using only splits and bonuses
 * whose ex-date has passed. Reading an index outside 0..size()-1 throws, so a later bar cannot be read.
 */
public final class History {

    private final SymbolSeries s;
    private final int size;
    private final int viewDay;
    private final TradingCalendar calendar;
    private final double lastFactor;

    History(SymbolSeries s, int size, int viewDay, TradingCalendar calendar) {
        this.s = s;
        this.size = size;
        this.viewDay = viewDay;
        this.calendar = calendar;
        this.lastFactor = s.factor[size - 1];
    }

    public String symbol() {
        return s.symbol;
    }

    public int size() {
        return size;
    }

    public int last() {
        return size - 1;
    }

    /** True if the latest bar is from the view's day itself. */
    public boolean tradedToday() {
        return s.cal[size - 1] == viewDay;
    }

    public LocalDate date(int i) {
        return calendar.day(s.cal[check(i)]);
    }

    private double scale(int i) {
        return s.factor[i] / lastFactor;
    }

    public double open(int i) {
        return s.open[check(i)] / 100.0 * scale(i);
    }

    public double high(int i) {
        return s.high[check(i)] / 100.0 * scale(i);
    }

    public double low(int i) {
        return s.low[check(i)] / 100.0 * scale(i);
    }

    public double close(int i) {
        return s.close[check(i)] / 100.0 * scale(i);
    }

    /** Shares traded, restated in the latest bar's shares. */
    public double volume(int i) {
        return s.qty[check(i)] / scale(i);
    }

    /** Rupees traded (not affected by splits). */
    public double tradedValue(int i) {
        return s.value[check(i)];
    }

    /** The latest close exactly as traded, in rupees. */
    public BigDecimal lastClose() {
        return BigDecimal.valueOf(s.close[size - 1], 2);
    }

    /** Average true range over the last n bars (simple mean), or NaN if there are fewer than n + 1 bars. */
    public double atr(int n) {
        if (n <= 0 || size < n + 1) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = size - n; i < size; i++) {
            double prevClose = close(i - 1);
            double tr = Math.max(high(i) - low(i), Math.max(Math.abs(high(i) - prevClose), Math.abs(low(i) - prevClose)));
            sum += tr;
        }
        return sum / n;
    }

    /** Lowest low of the last n bars, including the latest; NaN if fewer than n bars. */
    public double lowestLow(int n) {
        if (n <= 0 || size < n) {
            return Double.NaN;
        }
        double m = Double.MAX_VALUE;
        for (int i = size - n; i < size; i++) {
            m = Math.min(m, low(i));
        }
        return m;
    }

    /** Highest high of the n bars before the latest one; NaN if there are not that many. */
    public double highestHighBefore(int n) {
        if (n <= 0 || size < n + 1) {
            return Double.NaN;
        }
        double m = -Double.MAX_VALUE;
        for (int i = size - 1 - n; i < size - 1; i++) {
            m = Math.max(m, high(i));
        }
        return m;
    }

    /** Average volume of the n bars before the latest one; NaN if there are not that many. */
    public double averageVolumeBefore(int n) {
        if (n <= 0 || size < n + 1) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = size - 1 - n; i < size - 1; i++) {
            sum += volume(i);
        }
        return sum / n;
    }

    /** Simple average of the last n closes, including the latest; NaN if fewer than n bars. */
    public double sma(int n) {
        if (n <= 0 || size < n) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = size - n; i < size; i++) {
            sum += close(i);
        }
        return sum / n;
    }

    /**
     * Return from the close {@code lookback} bars ago to the close {@code skip} bars ago (skip 0 = the latest), or
     * NaN if there are not enough bars. Momentum uses lookback 126 and skip 21: six months, leaving out the last.
     */
    public double returnOver(int lookback, int skip) {
        if (lookback <= skip || skip < 0 || size < lookback + 1) {
            return Double.NaN;
        }
        return close(size - 1 - skip) / close(size - 1 - lookback) - 1;
    }

    /**
     * Relative strength index over the n closes-to-close changes ending {@code barsAgo} bars before the latest
     * (0 = ending at the latest), with simple averages of gains and losses (Cutler's RSI, so it needs no long
     * warm-up and gives the same value however much history there is). 0 to 100; NaN if not enough bars.
     */
    public double rsi(int n, int barsAgo) {
        int end = size - 1 - barsAgo;
        if (n <= 0 || barsAgo < 0 || end - n < 0) {
            return Double.NaN;
        }
        double gain = 0;
        double loss = 0;
        for (int i = end - n + 1; i <= end; i++) {
            double d = close(i) - close(i - 1);
            if (d > 0) {
                gain += d;
            } else {
                loss -= d;
            }
        }
        if (gain + loss == 0) {
            return 50;
        }
        return 100 * gain / (gain + loss);
    }

    /** Average traded value of the last n bars, including the latest; NaN if fewer than n bars. */
    public double averageTradedValue(int n) {
        if (n <= 0 || size < n) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = size - n; i < size; i++) {
            sum += s.value[i];
        }
        return sum / n;
    }

    private int check(int i) {
        if (i < 0 || i >= size) {
            throw new IndexOutOfBoundsException(s.symbol + ": bar " + i + " is outside 0.." + (size - 1)
                    + " (data after " + calendar.day(viewDay) + " cannot be read)");
        }
        return i;
    }
}
