package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.data.DqFlag.Check;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class DataQualityCheckerTest {

    private final DataQualityChecker checker = new DataQualityChecker();

    private static DailyPrice row(String open, String high, String low, String close, String last,
            String prev, long qty) {
        return new DailyPrice(LocalDate.of(2026, 9, 30), "TEST", "EQ", "INE000000000",
                new BigDecimal(open), new BigDecimal(high), new BigDecimal(low), new BigDecimal(close),
                new BigDecimal(last), new BigDecimal(prev), qty, new BigDecimal("1000.00"), 5);
    }

    private List<DqFlag> check(DailyPrice r) {
        return checker.check(List.of(r));
    }

    @Test
    void aCleanRowHasNoFlags() {
        assertThat(check(row("100", "110", "95", "105", "104", "100", 500))).isEmpty();
    }

    @Test
    void aMoveOfExactlyTwentyPercentIsACircuitLimitNotAFlag() {
        // PTCIL on 5 June 2024: 8226.00 to 9871.20
        assertThat(check(row("8476", "9871.20", "8150", "9871.20", "9871.20", "8226", 171800))).isEmpty();
    }

    @Test
    void aMoveOverTwentyPercentIsFlaggedWithTheSize() {
        List<DqFlag> flags = check(row("235", "248.39", "235", "248.39", "248.39", "134", 3804148));
        assertThat(flags).singleElement().satisfies(f -> {
            assertThat(f.check()).isEqualTo(Check.BIG_MOVE);
            assertThat(f.detail()).contains("+85.4%");
        });
    }

    @Test
    void aFallOverTwentyPercentIsFlagged() {
        List<DqFlag> flags = check(row("63.29", "70", "60", "63.29", "63.29", "98.92", 1000));
        assertThat(flags).singleElement().satisfies(f -> assertThat(f.detail()).contains("-36.0%"));
    }

    @Test
    void highBelowLowIsFlaggedOnceWithoutRangeNoise() {
        assertThat(check(row("100", "90", "95", "92", "92", "100", 10)))
                .extracting(DqFlag::check).containsExactly(Check.HIGH_BELOW_LOW);
    }

    @Test
    void aCloseOutsideTheDayRangeIsFlagged() {
        assertThat(check(row("100", "110", "95", "120", "104", "100", 10)))
                .extracting(DqFlag::check).containsExactly(Check.PRICE_OUTSIDE_RANGE);
    }

    @Test
    void anOpenOutsideTheDayRangeIsFlagged() {
        assertThat(check(row("90", "110", "95", "105", "104", "100", 10)))
                .extracting(DqFlag::check).containsExactly(Check.PRICE_OUTSIDE_RANGE);
    }

    @Test
    void aZeroLastPriceMeansNotReportedAndIsNotFlagged() {
        // debt securities print last = 0.00
        assertThat(check(row("990", "990", "970.20", "990", "0.00", "1000", 219))).isEmpty();
    }

    @Test
    void zeroVolumeIsFlagged() {
        assertThat(check(row("100", "110", "95", "105", "104", "100", 0)))
                .extracting(DqFlag::check).containsExactly(Check.ZERO_VOLUME);
    }

    @Test
    void aZeroCloseIsFlagged() {
        assertThat(check(row("0", "0", "0", "0", "0", "100", 10)))
                .extracting(DqFlag::check).contains(Check.NON_POSITIVE_CLOSE);
    }

    @Test
    void aZeroPreviousCloseSkipsTheMoveCheckInsteadOfDividingByZero() {
        assertThat(check(row("100", "110", "95", "105", "104", "0", 10))).isEmpty();
    }
}
