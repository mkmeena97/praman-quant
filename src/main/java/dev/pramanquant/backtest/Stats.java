package dev.pramanquant.backtest;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Statistics for judging a backtest honestly: Sharpe ratio, the deflated Sharpe ratio (which discounts the best
 * result for the number of variants tried; Bailey and Lopez de Prado, 2014) and a Monte Carlo of trade order.
 */
public final class Stats {

    static final double EULER_GAMMA = 0.5772156649015329;
    public static final int TRADING_DAYS_PER_YEAR = 252;

    private Stats() {}

    /** Daily returns of the equity curve. */
    public static double[] dailyReturns(List<EquityPoint> equity) {
        double[] r = new double[Math.max(0, equity.size() - 1)];
        for (int i = 1; i < equity.size(); i++) {
            double prev = equity.get(i - 1).equity().amount().doubleValue();
            r[i - 1] = prev > 0 ? equity.get(i).equity().amount().doubleValue() / prev - 1 : 0;
        }
        return r;
    }

    public static double mean(double[] x) {
        return x.length == 0 ? Double.NaN : Arrays.stream(x).sum() / x.length;
    }

    /** Sample standard deviation (n - 1). */
    public static double stdev(double[] x) {
        if (x.length < 2) {
            return Double.NaN;
        }
        double m = mean(x);
        double ss = 0;
        for (double v : x) {
            ss += (v - m) * (v - m);
        }
        return Math.sqrt(ss / (x.length - 1));
    }

    /** Sharpe ratio per period (no risk-free rate), or NaN if the returns do not vary. */
    public static double sharpe(double[] r) {
        double sd = stdev(r);
        return sd > 0 ? mean(r) / sd : Double.NaN;
    }

    public static double annualisedSharpe(double[] dailyReturns) {
        return sharpe(dailyReturns) * Math.sqrt(TRADING_DAYS_PER_YEAR);
    }

    /** Skewness (population, as in the deflated Sharpe paper). */
    public static double skewness(double[] x) {
        double m = mean(x);
        double m2 = 0;
        double m3 = 0;
        for (double v : x) {
            double d = v - m;
            m2 += d * d;
            m3 += d * d * d;
        }
        m2 /= x.length;
        m3 /= x.length;
        return m2 > 0 ? m3 / Math.pow(m2, 1.5) : 0;
    }

    /** Kurtosis, not excess: 3 for a normal distribution. */
    public static double kurtosis(double[] x) {
        double m = mean(x);
        double m2 = 0;
        double m4 = 0;
        for (double v : x) {
            double d = v - m;
            m2 += d * d;
            m4 += d * d * d * d;
        }
        m2 /= x.length;
        m4 /= x.length;
        return m2 > 0 ? m4 / (m2 * m2) : 3;
    }

    /**
     * Probability that the true Sharpe ratio exceeds {@code benchmark}, given the observed per-period Sharpe over n
     * returns with their skewness and kurtosis (probabilistic Sharpe ratio).
     */
    public static double probabilisticSharpe(double sr, double benchmark, int n, double skew, double kurt) {
        double denom = 1 - skew * sr + (kurt - 1) / 4 * sr * sr;
        if (n < 2 || !(denom > 0)) {
            return Double.NaN;
        }
        return normCdf((sr - benchmark) * Math.sqrt(n - 1) / Math.sqrt(denom));
    }

    /**
     * The Sharpe ratio the best of {@code trials} variants would reach by luck alone, when the variants' Sharpe
     * ratios vary with the given variance. Zero for a single trial.
     */
    public static double expectedMaxSharpe(int trials, double varianceOfSharpes) {
        if (trials <= 1 || !(varianceOfSharpes > 0)) {
            return 0;
        }
        return Math.sqrt(varianceOfSharpes) * ((1 - EULER_GAMMA) * normInv(1 - 1.0 / trials)
                + EULER_GAMMA * normInv(1 - 1.0 / (trials * Math.E)));
    }

    /**
     * Deflated Sharpe ratio: the probability that the strategy's true Sharpe is above zero after allowing for the
     * number of variants tried. Above 0.95 counts as significant.
     */
    public static double deflatedSharpe(double sr, int n, double skew, double kurt, int trials,
            double varianceOfSharpes) {
        return probabilisticSharpe(sr, expectedMaxSharpe(trials, varianceOfSharpes), n, skew, kurt);
    }

    /** Standard normal CDF, via the complementary error function. */
    public static double normCdf(double x) {
        return 0.5 * erfc(-x / Math.sqrt(2));
    }

    private static double erfc(double x) {
        // Chebyshev approximation of erfc from Numerical Recipes (3rd edition, "erfccheb"): close to double
        // precision over the whole range.
        double z = Math.abs(x);
        double t = 2 / (2 + z);
        double ty = 4 * t - 2;
        double[] cof = {-1.3026537197817094, 6.4196979235649026e-1, 1.9476473204185836e-2, -9.561514786808631e-3,
                -9.46595344482036e-4, 3.66839497852761e-4, 4.2523324806907e-5, -2.0278578112534e-5,
                -1.624290004647e-6, 1.303655835580e-6, 1.5626441722e-8, -8.5238095915e-8, 6.529054439e-9,
                5.059343495e-9, -9.91364156e-10, -2.27365122e-10, 9.6467911e-11, 2.394038e-12, -6.886027e-12,
                8.94487e-13, 3.13092e-13, -1.12708e-13, 3.81e-16, 7.106e-15, -1.523e-15, -9.4e-17, 1.21e-16,
                -2.8e-17};
        double d = 0;
        double dd = 0;
        for (int j = cof.length - 1; j > 0; j--) {
            double tmp = d;
            d = ty * d - dd + cof[j];
            dd = tmp;
        }
        double r = t * Math.exp(-z * z + 0.5 * (cof[0] + ty * d) - dd);
        return x >= 0 ? r : 2 - r;
    }

    /** Inverse standard normal CDF (Acklam's algorithm, relative error below 1.2e-9). */
    public static double normInv(double p) {
        if (!(p > 0 && p < 1)) {
            throw new IllegalArgumentException("p must be in (0, 1): " + p);
        }
        double[] a = {-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02, 1.383577518672690e+02,
                -3.066479806614716e+01, 2.506628277459239e+00};
        double[] b = {-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02, 6.680131188771972e+01,
                -1.328068155288572e+01};
        double[] c = {-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00, -2.549732539343734e+00,
                4.374664141464968e+00, 2.938163982698783e+00};
        double[] d = {7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00};
        double lo = 0.02425;
        double q;
        if (p < lo) {
            q = Math.sqrt(-2 * Math.log(p));
            return (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5])
                    / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
        }
        if (p > 1 - lo) {
            q = Math.sqrt(-2 * Math.log(1 - p));
            return -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5])
                    / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
        }
        q = p - 0.5;
        double r = q * q;
        return (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q
                / (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1);
    }

    /** Worst falls from a peak (as fractions) when the same trades happen in a random order. */
    public record MonteCarlo(int runs, double medianMaxDrawdown, double p95MaxDrawdown, double worstMaxDrawdown,
            double shareOfRunsLosingHalf) {}

    /**
     * Reshuffles the trades' rupee results {@code runs} times (fixed seed, so the answer repeats) and measures the
     * worst fall from a peak of the account, starting from {@code capital}, each time.
     */
    public static MonteCarlo monteCarloDrawdown(double[] tradePnl, double capital, int runs, long seed) {
        Random rnd = new Random(seed);
        double[] dd = new double[runs];
        int halved = 0;
        double[] order = tradePnl.clone();
        for (int k = 0; k < runs; k++) {
            for (int i = order.length - 1; i > 0; i--) {  // Fisher-Yates
                int j = rnd.nextInt(i + 1);
                double tmp = order[i];
                order[i] = order[j];
                order[j] = tmp;
            }
            double equity = capital;
            double peak = capital;
            double worst = 0;
            boolean lostHalf = false;
            for (double p : order) {
                equity += p;
                peak = Math.max(peak, equity);
                worst = Math.max(worst, 1 - equity / peak);
                lostHalf |= equity <= capital / 2;
            }
            dd[k] = worst;
            halved += lostHalf ? 1 : 0;
        }
        Arrays.sort(dd);
        return new MonteCarlo(runs, percentile(dd, 0.5), percentile(dd, 0.95), dd[runs - 1], (double) halved / runs);
    }

    /** Percentile of sorted values, linear between neighbours. */
    static double percentile(double[] sorted, double q) {
        double pos = q * (sorted.length - 1);
        int i = (int) Math.floor(pos);
        int j = Math.min(i + 1, sorted.length - 1);
        return sorted[i] + (pos - i) * (sorted[j] - sorted[i]);
    }
}
