package dev.pramanquant.data;

import java.time.LocalDate;

/** A data-quality finding on one row. The row stays in the raw table; later stages decide what to do. */
public record DqFlag(LocalDate tradeDate, String symbol, String series, Check check, String detail) {

    public enum Check {
        HIGH_BELOW_LOW,
        PRICE_OUTSIDE_RANGE,
        ZERO_VOLUME,
        NON_POSITIVE_CLOSE,
        BIG_MOVE
    }
}
