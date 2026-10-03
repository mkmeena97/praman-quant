package dev.pramanquant.plan;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A plan made at the close of {@code signalDate} for the next session. Buy only if the next open is at or below
 * {@code entryHigh} (never chase a gap) and above the stop. Then exit at the stop, the target or after
 * {@code maxHoldingDays} trading days, whichever comes first. All prices are as traded on the signal day.
 */
public record TradePlan(String symbol, Horizon horizon, String rule, LocalDate signalDate, Money signalClose,
        Money entryLow, Money entryHigh, Money stop, Money target, int maxHoldingDays, BigDecimal atr) {

    public TradePlan {
        if (!(stop.compareTo(Money.ZERO) > 0 && stop.compareTo(entryLow) < 0 && entryLow.compareTo(entryHigh) <= 0
                && entryHigh.compareTo(target) < 0 && maxHoldingDays > 0)) {
            throw new IllegalArgumentException("inconsistent plan for " + symbol + " on " + signalDate
                    + ": stop " + stop + ", entry " + entryLow + "-" + entryHigh + ", target " + target);
        }
    }
}
