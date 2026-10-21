package dev.pramanquant.regime;

/**
 * The roadmap's market trend filter (section "Market regime filter"), from the Nifty 50's closes:
 * BULLISH when the last close is above its 200-day average and the 50-day average is above the 200-day;
 * BEARISH when the last close is below its 200-day average and the 50-day average is below the 200-day;
 * SIDEWAYS otherwise; UNKNOWN with fewer than 200 closes.
 */
public enum Trend {
    BULLISH, SIDEWAYS, BEARISH, UNKNOWN;

    static final int LONG = 200;
    static final int SHORT = 50;

    /** @param closes the Nifty's closes, oldest first, ending on the day being classified */
    public static Trend of(double[] closes) {
        int n = closes.length;
        if (n < LONG) {
            return UNKNOWN;
        }
        double last = closes[n - 1];
        double longAvg = average(closes, n, LONG);
        double shortAvg = average(closes, n, SHORT);
        if (last > longAvg && shortAvg > longAvg) {
            return BULLISH;
        }
        if (last < longAvg && shortAvg < longAvg) {
            return BEARISH;
        }
        return SIDEWAYS;
    }

    private static double average(double[] c, int n, int days) {
        double sum = 0;
        for (int i = n - days; i < n; i++) {
            sum += c[i];
        }
        return sum / days;
    }
}
