package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** An open position. Mutable, engine-internal. */
final class Position {

    String symbol;
    final TradePlan plan;
    final int entryDay;
    final long entryQuantity;
    final Money entryPrice;
    final Money entryReference;
    final Money buyCharges;
    final Money lossAtStop;
    long quantity;
    Money stop;
    Money target;
    Money dividends = Money.ZERO;
    int daysHeld;
    int daysWithoutTrading;
    ExitReason exitAtNextOpen;

    Position(TradePlan plan, int entryDay, long quantity, Money entryReference, Money entryPrice, Money buyCharges,
            Money lossAtStop) {
        this.symbol = plan.symbol();
        this.plan = plan;
        this.entryDay = entryDay;
        this.entryQuantity = quantity;
        this.quantity = quantity;
        this.entryPrice = entryPrice;
        this.entryReference = entryReference;
        this.buyCharges = buyCharges;
        this.lossAtStop = lossAtStop;
        this.stop = plan.stop();
        this.target = plan.target();
    }

    Money cost() {
        return entryPrice.times(entryQuantity).plus(buyCharges);
    }

    /**
     * A split or bonus with factor f: shares held become quantity / f (fractions are lost, as with fractional
     * entitlements), and the stop and target are restated in the new shares, rounded against us.
     */
    void applySplit(BigDecimal f) {
        BigDecimal q = BigDecimal.valueOf(quantity).divide(f, 9, RoundingMode.HALF_UP);
        BigDecimal nearest = q.setScale(0, RoundingMode.HALF_UP);
        quantity = (q.subtract(nearest).abs().compareTo(new BigDecimal("0.000001")) < 0 ? nearest
                : q.setScale(0, RoundingMode.FLOOR)).longValueExact();
        stop = Money.of(stop.amount().multiply(f).setScale(2, RoundingMode.FLOOR));
        target = Money.of(target.amount().multiply(f).setScale(2, RoundingMode.CEILING));
    }
}
