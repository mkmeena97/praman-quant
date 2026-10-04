package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

/** Reference values computed separately with SciPy (scipy.stats.norm, skew, kurtosis with fisher=False). */
class StatsTest {

    static double[] returns() {
        double[] r = new double[250];
        for (int i = 0; i < r.length; i++) {
            r[i] = 0.0004 + 0.01 * Math.sin(i * 1.7) * (i % 3 == 0 ? 1.5 : 1.0);
        }
        return r;
    }

    @Test
    void normalDistributionMatchesScipy() {
        assertThat(Stats.normCdf(1.96)).isCloseTo(0.9750021048517795, within(1e-12));
        assertThat(Stats.normCdf(-0.5)).isCloseTo(0.3085375387259869, within(1e-12));
        assertThat(Stats.normInv(0.99)).isCloseTo(2.3263478740408408, within(1e-8));
        assertThat(Stats.normInv(0.01)).isCloseTo(-2.3263478740408408, within(1e-8));
        assertThat(Stats.normInv(0.3)).isCloseTo(-0.5244005127080409, within(1e-8));
    }

    @Test
    void sharpeSkewAndKurtosisMatchScipy() {
        double[] r = returns();
        assertThat(Stats.sharpe(r)).isCloseTo(0.05059680622487454, within(1e-12));
        assertThat(Stats.skewness(r)).isCloseTo(-0.016128619712996384, within(1e-10));
        assertThat(Stats.kurtosis(r)).isCloseTo(1.7606341116335353, within(1e-10));
        assertThat(Stats.annualisedSharpe(r)).isCloseTo(0.05059680622487454 * Math.sqrt(252), within(1e-10));
    }

    @Test
    void deflatedSharpeDiscountsForTheNumberOfVariantsTried() {
        double[] r = returns();
        double sr = Stats.sharpe(r);
        double sk = Stats.skewness(r);
        double ku = Stats.kurtosis(r);
        // one honest test: 79% likely the true Sharpe is above zero
        assertThat(Stats.probabilisticSharpe(sr, 0, r.length, sk, ku)).isCloseTo(0.7875312506039194, within(1e-7));
        assertThat(Stats.deflatedSharpe(sr, r.length, sk, ku, 1, 0.0009)).isCloseTo(0.7875312506039194, within(1e-7));
        // the same result picked as the best of 50 variants: luck alone would give 0.068, so only 39%
        assertThat(Stats.expectedMaxSharpe(50, 0.0009)).isCloseTo(0.06828909280261045, within(1e-8));
        assertThat(Stats.deflatedSharpe(sr, r.length, sk, ku, 50, 0.0009)).isCloseTo(0.3901232245388665, within(1e-6));
    }

    @Test
    void monteCarloOfTradeOrder() {
        // five losses and five gains of Rs 100 on Rs 1,000: all losses first is a 50% fall
        double[] pnl = {-100, -100, -100, -100, -100, 100, 100, 100, 100, 100};
        Stats.MonteCarlo mc = Stats.monteCarloDrawdown(pnl, 1000, 1000, 7);
        assertThat(mc.runs()).isEqualTo(1000);
        assertThat(mc.worstMaxDrawdown()).isLessThanOrEqualTo(0.5);
        assertThat(mc.p95MaxDrawdown()).isGreaterThan(mc.medianMaxDrawdown());
        assertThat(mc.medianMaxDrawdown()).isGreaterThan(0.1);
        // the same seed gives the same answer
        assertThat(Stats.monteCarloDrawdown(pnl, 1000, 1000, 7)).isEqualTo(mc);
        // only gains: never a fall
        assertThat(Stats.monteCarloDrawdown(new double[] {10, 20, 30}, 1000, 100, 1).worstMaxDrawdown()).isZero();
    }

    @Test
    void percentilesInterpolate() {
        assertThat(Stats.percentile(new double[] {1, 2, 3, 4, 5}, 0.5)).isEqualTo(3.0);
        assertThat(Stats.percentile(new double[] {0, 10}, 0.95)).isCloseTo(9.5, within(1e-12));
    }
}
