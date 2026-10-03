package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.time.LocalDate;

/**
 * One completed (or still open) trade. {@code netPnl} = sale proceeds after charges - purchase cost including
 * charges + dividends received. Quantities and prices are as traded; after a split or bonus the exit quantity
 * is larger than the entry quantity and the exit price is in the new shares.
 */
public record Trade(TradePlan plan, LocalDate entryDate, long entryQuantity, Money entryPrice, Money buyCharges,
        LocalDate exitDate, long exitQuantity, Money exitPrice, Money sellCharges, Money dividends,
        ExitReason exitReason, int daysHeld, Money netPnl) {

    public String symbol() {
        return plan.symbol();
    }

    /** Purchase cost including charges. */
    public Money cost() {
        return entryPrice.times(entryQuantity).plus(buyCharges);
    }
}
