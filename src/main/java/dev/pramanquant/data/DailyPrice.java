package dev.pramanquant.data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/** One row of the NSE end-of-day file: one security in one series on one day. Prices in rupees. */
public record DailyPrice(
        LocalDate tradeDate,
        String symbol,
        String series,
        String isin,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        BigDecimal last,
        BigDecimal prevClose,
        long tradedQty,
        BigDecimal tradedValue,
        int trades) {

    public DailyPrice {
        Objects.requireNonNull(tradeDate, "tradeDate");
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(series, "series");
        Objects.requireNonNull(open, "open");
        Objects.requireNonNull(high, "high");
        Objects.requireNonNull(low, "low");
        Objects.requireNonNull(close, "close");
        Objects.requireNonNull(last, "last");
        Objects.requireNonNull(prevClose, "prevClose");
        Objects.requireNonNull(tradedValue, "tradedValue");
        // isin may be null: very old files do not carry it
    }
}
