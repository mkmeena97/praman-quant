package dev.pramanquant.regime;

import java.util.Arrays;

/**
 * Classifies the latest day of a closing-price series (oldest first, ending on the day being classified):
 * <ul>
 * <li>trend: the last close at or above the average of the last {@value #TREND_DAYS} closes is UP, else DOWN;</li>
 * <li>volatility: the standard deviation of the last {@value #VOL_DAYS} daily log returns, compared with the median
 *     of that same measure on each of the previous {@value #VOL_HISTORY} days; above the median is VOLATILE.</li>
 * </ul>
 * Splitting at the median keeps calm and volatile days about equally common, so every condition has enough trades
 * to judge. Needs {@value #TREND_DAYS} closes and {@value #VOL_DAYS} + {@value #VOL_HISTORY} + 1 closes.
 */
public final class RegimeClassifier {

    static final int TREND_DAYS = 200;
    static final int VOL_DAYS = 20;
    static final int VOL_HISTORY = 200;

    private RegimeClassifier() {}

    public static Regime classify(double[] closes) {
        int n = closes.length;
        if (n < Math.max(TREND_DAYS, VOL_DAYS + VOL_HISTORY + 1)) {
            return Regime.UNKNOWN;
        }
        double sum = 0;
        for (int i = n - TREND_DAYS; i < n; i++) {
            sum += closes[i];
        }
        boolean up = closes[n - 1] >= sum / TREND_DAYS;
        double now = vol(closes, n - 1);
        double[] past = new double[VOL_HISTORY];
        for (int k = 0; k < VOL_HISTORY; k++) {
            past[k] = vol(closes, n - 2 - k);
        }
        Arrays.sort(past);
        double median = (past[VOL_HISTORY / 2 - 1] + past[VOL_HISTORY / 2]) / 2;
        boolean volatile_ = now > median;
        return up ? (volatile_ ? Regime.UP_VOLATILE : Regime.UP_CALM)
                : (volatile_ ? Regime.DOWN_VOLATILE : Regime.DOWN_CALM);
    }

    /** Standard deviation of the {@value #VOL_DAYS} daily log returns ending at index {@code end}. */
    static double vol(double[] c, int end) {
        double[] r = new double[VOL_DAYS];
        double mean = 0;
        for (int k = 0; k < VOL_DAYS; k++) {
            r[k] = Math.log(c[end - k] / c[end - k - 1]);
            mean += r[k];
        }
        mean /= VOL_DAYS;
        double ss = 0;
        for (double x : r) {
            ss += (x - mean) * (x - mean);
        }
        return Math.sqrt(ss / (VOL_DAYS - 1));
    }
}
