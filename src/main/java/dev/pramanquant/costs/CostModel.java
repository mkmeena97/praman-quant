package dev.pramanquant.costs;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Charges on one equity delivery order, worked out the way a contract note does: each charge rounded to the
 * paisa (STT to the rupee), and GST on the rounded brokerage, exchange charge, SEBI fee and DP charge. Pure
 * arithmetic on Money, so the same order always costs exactly the same.
 */
public final class CostModel {

    public enum Side { BUY, SELL }

    /** One order's charges. {@link #total()} is what leaves the account on top of (or out of) the trade value. */
    public record Charges(Money brokerage, Money stt, Money exchange, Money sebi, Money stampDuty, Money dp,
            Money gst) {

        public Money total() {
            return brokerage.plus(stt).plus(exchange).plus(sebi).plus(stampDuty).plus(dp).plus(gst);
        }
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final String broker;
    private final CostProperties.Delivery rates;

    public CostModel(String broker, CostProperties.Delivery rates) {
        this.broker = Objects.requireNonNull(broker);
        this.rates = Objects.requireNonNull(rates);
    }

    /**
     * The cost model a run asked for: blank means the default broker, otherwise the key of one of the alternatives
     * (case does not matter). An unknown name fails and lists the known ones, so a typo never silently runs Upstox.
     */
    public static CostModel select(CostProperties costs, String name) {
        if (name == null || name.isBlank() || name.equalsIgnoreCase(costs.broker())) {
            return new CostModel(costs.broker(), costs.delivery());
        }
        for (var e : costs.alternatives().entrySet()) {
            if (e.getKey().equalsIgnoreCase(name) || e.getValue().broker().equalsIgnoreCase(name)) {
                return new CostModel(e.getValue().broker(), e.getValue().delivery());
            }
        }
        throw new IllegalArgumentException("Unknown broker '" + name + "'. Known: " + costs.broker().toLowerCase()
                + (costs.alternatives().isEmpty() ? "" : ", " + String.join(", ", costs.alternatives().keySet())));
    }

    public String broker() {
        return broker;
    }

    /** Charges on a delivery buy of the given trade value (fill price times quantity). */
    public Charges deliveryBuy(Money tradeValue) {
        requirePositive(tradeValue);
        Money brokerage = Money.of(rates.brokeragePerOrder());
        Money exchange = pct(tradeValue, rates.exchangePct());
        Money sebi = pct(tradeValue, rates.sebiPct());
        return new Charges(brokerage, stt(tradeValue, rates.sttBuyPct()), exchange, sebi,
                pct(tradeValue, rates.stampDutyBuyPct()), Money.ZERO, gst(brokerage, exchange, sebi, Money.ZERO));
    }

    /**
     * Charges on a delivery sell. The DP charge is taken once per stock per day, so only the first sell of a
     * stock on a day pays it.
     */
    public Charges deliverySell(Money tradeValue, boolean firstSellOfThisStockToday) {
        requirePositive(tradeValue);
        Money brokerage = Money.of(rates.brokeragePerOrder());
        Money exchange = pct(tradeValue, rates.exchangePct());
        Money sebi = pct(tradeValue, rates.sebiPct());
        Money dp = firstSellOfThisStockToday ? Money.of(rates.dpChargePerSell()) : Money.ZERO;
        return new Charges(brokerage, stt(tradeValue, rates.sttSellPct()), exchange, sebi, Money.ZERO, dp,
                gst(brokerage, exchange, sebi, dp));
    }

    /**
     * The price we assume we actually get: worse than the reference price by the slippage, rounded against us
     * to the paisa (a buy rounds up, a sell rounds down).
     */
    public Money fillPrice(Side side, Money referencePrice) {
        requirePositive(referencePrice);
        BigDecimal slip = rates.slippagePerSidePct().divide(HUNDRED);
        BigDecimal factor = side == Side.BUY ? BigDecimal.ONE.add(slip) : BigDecimal.ONE.subtract(slip);
        BigDecimal raw = referencePrice.amount().multiply(factor);
        return Money.of(raw.setScale(2, side == Side.BUY ? RoundingMode.CEILING : RoundingMode.FLOOR));
    }

    private static Money pct(Money value, BigDecimal pct) {
        return value.times(pct.divide(HUNDRED));
    }

    /** STT is rounded to the nearest rupee. */
    private static Money stt(Money value, BigDecimal pct) {
        return Money.of(value.amount().multiply(pct).divide(HUNDRED).setScale(0, RoundingMode.HALF_UP));
    }

    private Money gst(Money brokerage, Money exchange, Money sebi, Money dp) {
        return pct(brokerage.plus(exchange).plus(sebi).plus(dp), rates.gstPct());
    }

    private static void requirePositive(Money m) {
        if (m.amount().signum() <= 0) {
            throw new IllegalArgumentException("must be positive: " + m);
        }
    }
}
