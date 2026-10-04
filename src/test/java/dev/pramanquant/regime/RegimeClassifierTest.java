package dev.pramanquant.regime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RegimeClassifierTest {

    /** 300 closes: a steady drift with a zig-zag of the given size; the last 20 days zig-zag lastSize instead (smaller = calm, larger = volatile; equal would be a coin toss at the median). */
    static double[] series(double drift, double size, double lastSize) {
        double[] c = new double[300];
        double logPrice = Math.log(100);
        for (int i = 0; i < c.length; i++) {
            double a = i >= c.length - 20 ? lastSize : size;
            c[i] = Math.exp(logPrice + drift * i + (i % 2 == 0 ? a : -a));
        }
        return c;
    }

    @Test
    void aRisingCalmMarket() {
        assertThat(RegimeClassifier.classify(series(0.002, 0.004, 0.002))).isEqualTo(Regime.UP_CALM);
    }

    @Test
    void aRisingMarketWhoseSwingsJustGrew() {
        assertThat(RegimeClassifier.classify(series(0.002, 0.004, 0.012))).isEqualTo(Regime.UP_VOLATILE);
    }

    @Test
    void aFallingMarket() {
        assertThat(RegimeClassifier.classify(series(-0.002, 0.004, 0.002))).isEqualTo(Regime.DOWN_CALM);
        assertThat(RegimeClassifier.classify(series(-0.002, 0.004, 0.012))).isEqualTo(Regime.DOWN_VOLATILE);
    }

    @Test
    void tooLittleHistoryIsUnknown() {
        double[] c = new double[220];
        java.util.Arrays.fill(c, 100);
        assertThat(RegimeClassifier.classify(c)).isEqualTo(Regime.UNKNOWN);
        assertThat(RegimeClassifier.classify(new double[0])).isEqualTo(Regime.UNKNOWN);
    }
}
