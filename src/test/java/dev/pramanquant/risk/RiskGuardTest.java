package dev.pramanquant.risk;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.money.Money;
import dev.pramanquant.regime.Trend;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class RiskGuardTest {

    static final RiskProperties MODERATE = PositionSizerTest.MODERATE;   // 2% daily, 5/8/10% drawdown, 6 losses
    static final GuardProperties GUARD = new GuardProperties(20, 60, new BigDecimal("40"), true);
    static final RiskGuard.Market CALM = new RiskGuard.Market(Trend.BULLISH, 65);

    final RiskGuard.Run run = new RiskGuard(MODERATE, GUARD).start();

    static Money rs(String x) {
        return Money.of(x);
    }

    @Test
    void anOrdinaryDayAllowsFullSize() {
        RiskGuard.Decision d = run.atClose(0, rs("50000"), CALM);
        assertThat(d.blocked()).isFalse();
        assertThat(d.sizeFactor()).isEqualByComparingTo("1");
    }

    @Test
    void fivePercentBelowThePeakHalvesNewPositions() {
        run.atClose(0, rs("100000"), CALM);
        run.atClose(1, rs("98500"), CALM);
        run.atClose(2, rs("97000"), CALM);
        RiskGuard.Decision d = run.atClose(3, rs("95000"), CALM);   // 5.0% below 100,000, 2.06% today
        assertThat(d.blocked()).isTrue();                          // the daily brake comes first
        d = run.atClose(4, rs("95000"), CALM);
        assertThat(d.blocked()).isFalse();
        assertThat(d.sizeFactor()).isEqualByComparingTo("0.5");
        assertThat(d.note()).isEqualTo("half size: account 5.0% below its peak");
    }

    @Test
    void aTwoPercentDayStopsNewTradesForThatDayOnly() {
        run.atClose(0, rs("100000"), CALM);
        assertThat(run.atClose(1, rs("98000"), CALM).blockedBy()).isEqualTo("daily loss brake (account fell 2.0% today)");
        assertThat(run.atClose(2, rs("98000"), CALM).blocked()).isFalse();
    }

    @Test
    void eightPercentBelowThePeakPausesTwentyDaysThenStartsAfresh() {
        run.atClose(0, rs("100000"), CALM);
        for (int d = 1; d <= 4; d++) {
            run.atClose(d, rs(String.valueOf(100000 - 1600 * d)), CALM);   // under 2% a day
        }
        RiskGuard.Decision d = run.atClose(5, rs("92000"), CALM);   // 8% below the peak
        assertThat(d.blockedBy()).startsWith("drawdown brake (8.0% below the peak)");
        assertThat(run.atClose(24, rs("92000"), CALM).blocked()).isTrue();
        RiskGuard.Decision after = run.atClose(25, rs("92000"), CALM);
        assertThat(after.blocked()).isFalse();
        assertThat(after.sizeFactor()).isEqualByComparingTo("1");   // the peak was reset to 92,000
    }

    @Test
    void sixLosingTradesInARowTripTheKillSwitch() {
        run.atClose(0, rs("100000"), CALM);
        for (int i = 0; i < 5; i++) {
            run.tradeClosed(rs("-100"));
        }
        assertThat(run.atClose(1, rs("100000"), CALM).blocked()).isFalse();
        run.tradeClosed(rs("-100"));
        RiskGuard.Decision d = run.atClose(2, rs("100000"), CALM);
        assertThat(d.blockedBy()).isEqualTo("kill switch (6 losing trades in a row): no new trades for 60 trading days");
        assertThat(run.atClose(61, rs("100000"), CALM).blocked()).isTrue();
        assertThat(run.atClose(62, rs("100000"), CALM).blocked()).isFalse();
    }

    @Test
    void aWinBreaksTheLosingStreak() {
        run.atClose(0, rs("100000"), CALM);
        for (int i = 0; i < 5; i++) {
            run.tradeClosed(rs("-100"));
        }
        run.tradeClosed(rs("50"));
        run.tradeClosed(rs("-100"));
        assertThat(run.atClose(1, rs("100000"), CALM).blocked()).isFalse();
    }

    @Test
    void tenPercentBelowThePeakTripsTheKillSwitch() {
        run.atClose(0, rs("100000"), CALM);
        for (int d = 1; d <= 9; d++) {
            run.atClose(d, rs(String.valueOf(100000 - 1000 * d)), new RiskGuard.Market(Trend.BEARISH, 30));
        }
        assertThat(run.atClose(10, rs("90000"), CALM).blockedBy()).startsWith("kill switch (10.0% below the highest value)");
    }

    @Test
    void aFallingMarketOrWeakBreadthBlocksNewLongs() {
        assertThat(run.atClose(0, rs("100000"), new RiskGuard.Market(Trend.BEARISH, 60)).blockedBy())
                .startsWith("market falling");
        assertThat(run.atClose(1, rs("100000"), new RiskGuard.Market(Trend.SIDEWAYS, 39)).blockedBy())
                .startsWith("weak market breadth (39% of stocks");
        assertThat(run.atClose(2, rs("100000"), new RiskGuard.Market(Trend.SIDEWAYS, 40)).blocked()).isFalse();
        assertThat(run.atClose(3, rs("100000"), new RiskGuard.Market(Trend.UNKNOWN, Double.NaN)).blocked()).isFalse();
    }

    @Test
    void offAllowsEverything() {
        RiskGuard.Run off = RiskGuard.OFF.start();
        off.atClose(0, rs("100000"), CALM);
        assertThat(off.atClose(1, rs("50000"), new RiskGuard.Market(Trend.BEARISH, 1)).blocked()).isFalse();
        assertThat(RiskGuard.OFF.enabled()).isFalse();
    }

    @Test
    void correlationOfReturns() {
        double[] a = new double[30];
        double[] b = new double[30];
        double[] c = new double[30];
        for (int i = 0; i < 30; i++) {
            a[i] = Math.sin(i);
            b[i] = 2 * Math.sin(i) + 0.001;
            c[i] = -Math.sin(i);
        }
        assertThat(RiskGuard.correlation(a, b)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(RiskGuard.correlation(a, c)).isCloseTo(-1.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(RiskGuard.correlation(new double[5], new double[5])).isNaN();
    }

    @Test
    void brakePausesCannotWalkTheAccountPastTheKillSwitch() {
        run.atClose(0, rs("100000"), CALM);
        run.atClose(1, rs("98500"), CALM);
        run.atClose(2, rs("97000"), CALM);
        run.atClose(3, rs("95500"), CALM);
        run.atClose(4, rs("94000"), CALM);
        assertThat(run.atClose(5, rs("92000"), CALM).blockedBy()).startsWith("drawdown brake");
        assertThat(run.atClose(25, rs("92000"), CALM).blocked()).isFalse();   // pause over, peak now 92,000
        run.atClose(26, rs("91000"), CALM);
        // 1.1% below the new peak, but 10% below the highest value ever
        assertThat(run.atClose(27, rs("90000"), CALM).blockedBy()).startsWith("kill switch (10.0% below the highest");
    }
}
