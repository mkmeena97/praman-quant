package dev.pramanquant.risk;

import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.money.Money;
import dev.pramanquant.regime.Trend;
import java.math.BigDecimal;

/**
 * The portfolio brakes of the roadmap's risk engine, checked at each close before any new trade is considered.
 * They can only stop or shrink new trades, never enlarge one, and they never sell what is already held (open
 * positions keep their own stops). In order:
 * <ol>
 * <li>a pause after a brake tripped (below) still running: no new trades;</li>
 * <li>kill switch: equity kill-switch-drawdown-pct below its peak, or kill-switch-consecutive-losses closed
 *     trades lost in a row: no new trades for kill-switch-pause-days;</li>
 * <li>drawdown brake 2: equity drawdown-stop-pct below its peak: no new trades for brake-pause-days;</li>
 * <li>daily brake: equity fell daily-loss-brake-pct or more since the previous close: no new trades today;</li>
 * <li>market filters: no new long trades while the Nifty is in a falling trend, or while fewer than
 *     breadth-min-pct of universe stocks are above their 200-day average;</li>
 * <li>drawdown brake 1: equity drawdown-halve-pct below its peak: every new position at half size.</li>
 * </ol>
 * A pause ends with the peak reset to the equity at that time and the losing streak cleared; in a backtest this
 * stands in for the roadmap's manual review. The kill switch's 10% is measured from the highest equity ever, which
 * only the end of a kill-switch pause resets, so repeated brake pauses cannot walk the account down past it. One guard is made per run ({@link #start()}).
 */
public final class RiskGuard {

    /** No brakes at all: the rules the paper account 'main' was opened with. */
    public static final RiskGuard OFF = new RiskGuard(null, null);

    private static final BigDecimal HALF = new BigDecimal("0.5");

    private final RiskProperties risk;
    private final GuardProperties guard;

    public RiskGuard(RiskProperties risk, GuardProperties guard) {
        this.risk = risk;
        this.guard = guard;
    }

    public boolean enabled() {
        return risk != null;
    }

    /**
     * What may happen at this close. {@code blockedBy} is null when new trades are allowed, and then
     * {@code sizeFactor} (1 or 0.5) scales every new position; {@code note} says why it is not 1.
     */
    public record Decision(String blockedBy, BigDecimal sizeFactor, String note) {

        static final Decision ALLOW = new Decision(null, BigDecimal.ONE, null);

        public boolean blocked() {
            return blockedBy != null;
        }
    }

    /** The market at the close: the Nifty's trend and the breadth of the universe (NaN if unknown). */
    public record Market(Trend trend, double breadthPct) {}

    public Run start() {
        return new Run();
    }

    /** The guard's state through one run. */
    public final class Run {
        private Money peak;
        // The kill switch measures from the highest equity ever, which a brake pause never resets
        private Money highWater;
        private Money previousClose;
        private int lossesInARow;
        private int pausedUntil = -1;
        private String pauseReason;
        private boolean killSwitchOn;

        /** Tells the guard a trade has closed (not a position still open at the end of a backtest). */
        public void tradeClosed(Money netPnl) {
            lossesInARow = netPnl.amount().signum() < 0 ? lossesInARow + 1 : 0;
        }

        /**
         * The decision at the close of trading day {@code day} (an increasing index), with the equity at this
         * close. Call once per day, every day, so the peak and the previous close are kept.
         */
        public Decision atClose(int day, Money equity, Market market) {
            Money before = previousClose;
            previousClose = equity;
            if (!enabled()) {
                return Decision.ALLOW;
            }
            if (pausedUntil >= 0 && day >= pausedUntil) {
                pausedUntil = -1;
                pauseReason = null;
                peak = equity;
                lossesInARow = 0;
                if (killSwitchOn) {
                    highWater = equity;   // only the review after a kill switch starts the count afresh
                }
                killSwitchOn = false;
            }
            if (peak == null || equity.compareTo(peak) > 0) {
                peak = equity;
            }
            if (highWater == null || equity.compareTo(highWater) > 0) {
                highWater = equity;
            }
            double drawdown = fallPct(peak, equity);
            double fromHigh = fallPct(highWater, equity);
            boolean kill = fromHigh >= risk.killSwitchDrawdownPct().doubleValue()
                    || lossesInARow >= risk.killSwitchConsecutiveLosses();
            // The kill switch also trips during a drawdown-brake pause, and then replaces it
            if (kill && !killSwitchOn) {
                killSwitchOn = true;
                return pause(day, guard.killSwitchPauseDays(), "kill switch ("
                        + (fromHigh >= risk.killSwitchDrawdownPct().doubleValue()
                                ? String.format("%.1f%% below the highest value", fromHigh)
                                : lossesInARow + " losing trades in a row")
                        + "): no new trades for " + guard.killSwitchPauseDays() + " trading days");
            }
            if (pausedUntil >= 0) {
                return new Decision(pauseReason, BigDecimal.ZERO, null);
            }
            if (drawdown >= risk.drawdownStopPct().doubleValue()) {
                return pause(day, guard.brakePauseDays(), String.format("drawdown brake (%.1f%% below the peak):"
                        + " no new trades for %d trading days", drawdown, guard.brakePauseDays()));
            }
            if (before != null && before.amount().signum() > 0) {
                double fall = fallPct(before, equity);
                if (fall >= risk.dailyLossBrakePct().doubleValue()) {
                    return new Decision(String.format("daily loss brake (account fell %.1f%% today)", fall),
                            BigDecimal.ZERO, null);
                }
            }
            if (guard.trendFilter() && market.trend() == Trend.BEARISH) {
                return new Decision("market falling (Nifty below its 200-day average, 50-day below 200-day)",
                        BigDecimal.ZERO, null);
            }
            if (!Double.isNaN(market.breadthPct()) && market.breadthPct() < guard.breadthMinPct().doubleValue()) {
                return new Decision(String.format("weak market breadth (%.0f%% of stocks above their 200-day"
                        + " average, minimum %s%%)", market.breadthPct(), guard.breadthMinPct().toPlainString()),
                        BigDecimal.ZERO, null);
            }
            if (drawdown >= risk.drawdownHalvePct().doubleValue()) {
                return new Decision(null, HALF, String.format("half size: account %.1f%% below its peak", drawdown));
            }
            return Decision.ALLOW;
        }

        /** How far {@code now} is below {@code from}, in percent, exact to 6 decimals (0 if not below). */
        private static double fallPct(Money from, Money now) {
            if (from.amount().signum() <= 0) {
                return 0;
            }
            return from.amount().subtract(now.amount()).multiply(BigDecimal.valueOf(100))
                    .divide(from.amount(), 6, java.math.RoundingMode.HALF_UP).doubleValue();
        }

        private Decision pause(int day, int days, String reason) {
            pausedUntil = day + days;
            pauseReason = reason;
            return new Decision(reason, BigDecimal.ZERO, null);
        }
    }

    /**
     * Pearson correlation of two daily return series of equal length (NaN pairs skipped); NaN with fewer than
     * 20 usable days.
     */
    public static double correlation(double[] a, double[] b) {
        int n = 0;
        double sa = 0;
        double sb = 0;
        for (int i = 0; i < a.length; i++) {
            if (!Double.isNaN(a[i]) && !Double.isNaN(b[i])) {
                n++;
                sa += a[i];
                sb += b[i];
            }
        }
        if (n < 20) {
            return Double.NaN;
        }
        double ma = sa / n;
        double mb = sb / n;
        double cov = 0;
        double va = 0;
        double vb = 0;
        for (int i = 0; i < a.length; i++) {
            if (!Double.isNaN(a[i]) && !Double.isNaN(b[i])) {
                cov += (a[i] - ma) * (b[i] - mb);
                va += (a[i] - ma) * (a[i] - ma);
                vb += (b[i] - mb) * (b[i] - mb);
            }
        }
        return va == 0 || vb == 0 ? Double.NaN : cov / Math.sqrt(va * vb);
    }

    /** Correlation above this counts the pair as one position (risk.yaml correlation-limit). */
    public double correlationLimit() {
        return risk == null ? Double.NaN : risk.correlationLimit().doubleValue();
    }

    /** Days of returns used for the correlation (risk.yaml correlation-window-days). */
    public int correlationDays() {
        return risk == null ? 0 : risk.correlationWindowDays();
    }
}
