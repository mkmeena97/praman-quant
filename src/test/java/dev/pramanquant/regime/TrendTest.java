package dev.pramanquant.regime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TrendTest {

    static double[] series(int n, java.util.function.IntToDoubleFunction f) {
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = f.applyAsDouble(i);
        }
        return x;
    }

    @Test
    void risingIsBullishFallingIsBearish() {
        assertThat(Trend.of(series(250, i -> 100 + i))).isEqualTo(Trend.BULLISH);
        assertThat(Trend.of(series(250, i -> 400 - i))).isEqualTo(Trend.BEARISH);
    }

    @Test
    void aDropBelowTheLongAverageAfterARiseIsSideways() {
        // 50-day average still above the 200-day one, but today's close fell below the 200-day average
        double[] x = series(250, i -> i < 249 ? 100 + i : 100);
        assertThat(Trend.of(x)).isEqualTo(Trend.SIDEWAYS);
    }

    @Test
    void tooShortIsUnknown() {
        assertThat(Trend.of(series(199, i -> 100))).isEqualTo(Trend.UNKNOWN);
    }
}
