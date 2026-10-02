package dev.pramanquant.data;

import dev.pramanquant.data.DqFlag.Check;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Row-level checks from the roadmap's data layer. A flagged stock is marked unusable for that day
 * by later stages; nothing is silently fixed here. Checks that need other days (missing trading
 * day, stale data, second-source mismatch) come with the trading calendar.
 */
public final class DataQualityChecker {

    /** A day move beyond 20% needs an explanation (corporate action or circuit limit). Exactly 20% passes. */
    private static final BigDecimal MOVE_LIMIT = new BigDecimal("0.20");

    public List<DqFlag> check(List<DailyPrice> rows) {
        List<DqFlag> flags = new ArrayList<>();
        for (DailyPrice r : rows) {
            if (r.high().compareTo(r.low()) < 0) {
                flags.add(flag(r, Check.HIGH_BELOW_LOW, "high " + r.high() + " is below low " + r.low()));
            } else {
                outside(flags, r, "open", r.open());
                outside(flags, r, "close", r.close());
                outside(flags, r, "last", r.last());
            }
            if (r.tradedQty() == 0) {
                flags.add(flag(r, Check.ZERO_VOLUME, "no shares traded"));
            }
            if (r.close().signum() <= 0) {
                flags.add(flag(r, Check.NON_POSITIVE_CLOSE, "close is " + r.close()));
            }
            if (r.prevClose().signum() > 0) {
                BigDecimal change = r.close().subtract(r.prevClose());
                if (change.abs().compareTo(r.prevClose().multiply(MOVE_LIMIT)) > 0) {
                    BigDecimal pct = change.multiply(BigDecimal.valueOf(100))
                            .divide(r.prevClose(), 1, RoundingMode.HALF_UP);
                    flags.add(flag(r, Check.BIG_MOVE, "close " + r.close() + " vs previous close "
                            + r.prevClose() + " (" + (pct.signum() > 0 ? "+" : "") + pct + "%)"));
                }
            }
        }
        return flags;
    }

    private static void outside(List<DqFlag> flags, DailyPrice r, String name, BigDecimal value) {
        // NSE prints last = 0.00 for debt securities with no last traded price; that means "not
        // reported", so it is skipped here. Open and close are never excused.
        if (name.equals("last") && value.signum() == 0) {
            return;
        }
        if (value.compareTo(r.low()) < 0 || value.compareTo(r.high()) > 0) {
            flags.add(flag(r, Check.PRICE_OUTSIDE_RANGE,
                    name + " " + value + " is outside low " + r.low() + " to high " + r.high()));
        }
    }

    private static DqFlag flag(DailyPrice r, Check check, String detail) {
        return new DqFlag(r.tradeDate(), r.symbol(), r.series(), check, detail);
    }
}
