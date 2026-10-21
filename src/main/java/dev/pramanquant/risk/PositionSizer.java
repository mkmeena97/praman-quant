package dev.pramanquant.risk;

import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.costs.CostModel.Side;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Sizes from risk, not from how attractive a stock looks (roadmap: "Position sizing and allocation"). The
 * quantity is the largest one that keeps every limit:
 * <ul>
 * <li>loss if the stop is hit, buying at the top of the entry range, with all charges and slippage: at most
 *     max-loss-per-trade-pct of equity;</li>
 * <li>loss if the stock gaps gap-atr-multiple x ATR below the stop: at most max-gap-loss-pct of equity;</li>
 * <li>position value: at most max-capital-per-stock-pct of equity, and at most
 *     max-order-pct-of-daily-traded-value of the stock's average daily traded value;</li>
 * <li>cost of the purchase including charges: at most the free cash.</li>
 * </ul>
 * Then the trade is refused if its charges (buy, and sell at the stop) exceed max-charges-to-loss-pct of the
 * loss at the stop: the position is too small to pay for itself, and a smaller one would be worse. Finally the
 * portfolio limits block the trade outright: max-open-positions, and max-open-risk-pct for all stops hit
 * together. A size factor below 1 (a drawdown brake or a correlated holding) scales the quantity after the
 * limits, before those last checks, so they judge the final quantity.
 */
public final class PositionSizer implements Sizer {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Money MIN_PRICE = Money.of("0.05");

    private final RiskProperties risk;
    private final CostModel costs;

    public PositionSizer(RiskProperties risk, CostModel costs) {
        this.risk = risk;
        this.costs = costs;
    }

    @Override
    public Sizing size(SizingRequest r) {
        TradePlan p = r.plan();
        if (r.openPositions() >= risk.maxOpenPositions()) {
            return Sizing.none("max open positions (" + risk.maxOpenPositions() + ")");
        }
        if (r.equity().compareTo(Money.ZERO) <= 0) {
            return Sizing.none("no equity");
        }
        Money buyFill = costs.fillPrice(Side.BUY, p.entryHigh());
        Money stopFill = costs.fillPrice(Side.SELL, p.stop());
        Money gapPrice = p.stop().minus(Money.of(p.atr().multiply(risk.gapAtrMultiple())));
        Money gapFill = costs.fillPrice(Side.SELL, gapPrice.compareTo(MIN_PRICE) < 0 ? MIN_PRICE : gapPrice);

        Money lossBudget = pct(r.equity(), risk.maxLossPerTradePct());
        Money gapBudget = pct(r.equity(), risk.maxGapLossPct());
        // Each limit on its own, so the reason given for the final quantity is the limit that actually binds.
        long affordable = floorDiv(r.cash(), buyFill);
        long byCash = largest(q -> buyCost(q, buyFill).compareTo(r.cash()) <= 0, affordable);
        long byStockCap = floorDiv(pct(r.equity(), risk.maxCapitalPerStockPct()), buyFill);
        long byLiquidity = r.averageTradedValue() > 0
                ? floorDiv(Money.of(BigDecimal.valueOf(r.averageTradedValue())
                        .multiply(risk.maxOrderPctOfDailyTradedValue()).divide(HUNDRED)), buyFill)
                : 0;
        long searchMax = Math.max(affordable, byStockCap);
        long byLoss = largest(q -> loss(q, buyFill, stopFill).compareTo(lossBudget) <= 0, searchMax);
        long byGap = largest(q -> loss(q, buyFill, gapFill).compareTo(gapBudget) <= 0, searchMax);
        long qty = Math.min(Math.min(Math.min(byLiquidity, byStockCap), byCash), Math.min(byLoss, byGap));
        String limit = qty == byLiquidity ? "liquidity cap"
                : qty == byStockCap ? "max capital per stock"
                : qty == byCash ? "not enough cash"
                : qty == byLoss ? "loss at stop"
                : "gap loss";
        if (qty > 0 && r.sizeFactor().compareTo(BigDecimal.ONE) < 0) {
            qty = BigDecimal.valueOf(qty).multiply(r.sizeFactor()).setScale(0, RoundingMode.FLOOR).longValue();
            limit = "reduced size";
            if (qty <= 0) {
                return Sizing.none("reduced size rounds to zero shares");
            }
        }
        if (qty <= 0) {
            return Sizing.none(switch (limit) {
                case "loss at stop" -> "loss at stop above the per-trade limit even for 1 share";
                case "gap loss" -> "gap loss above its limit even for 1 share";
                default -> limit;
            });
        }
        Money lossAtStop = loss(qty, buyFill, stopFill);
        Money charges = costs.deliveryBuy(buyFill.times(qty)).total()
                .plus(costs.deliverySell(stopFill.times(qty), true).total());
        if (charges.amount().multiply(HUNDRED)
                .compareTo(lossAtStop.amount().multiply(risk.maxChargesToLossPct())) > 0) {
            return Sizing.none("charges above " + risk.maxChargesToLossPct().toPlainString()
                    + "% of the loss at stop (position too small to pay its costs)");
        }
        if (r.openRisk().plus(lossAtStop).compareTo(pct(r.equity(), risk.maxOpenRiskPct())) > 0) {
            return Sizing.none("open risk limit (" + risk.maxOpenRiskPct().toPlainString() + "% of equity)");
        }
        return new Sizing(qty, lossAtStop, loss(qty, buyFill, gapFill), limit);
    }

    /** Rupees spent on a purchase: shares plus charges. */
    Money buyCost(long qty, Money fill) {
        Money value = fill.times(qty);
        return value.plus(costs.deliveryBuy(value).total());
    }

    /** Rupees lost buying at one fill and selling at another, all charges included (DP charged on the sell). */
    Money loss(long qty, Money buyFill, Money sellFill) {
        Money sellValue = sellFill.times(qty);
        Money proceeds = sellValue.minus(costs.deliverySell(sellValue, true).total());
        return buyCost(qty, buyFill).minus(proceeds);
    }

    private static Money pct(Money m, BigDecimal pct) {
        return m.times(pct.divide(HUNDRED));
    }

    private static long floorDiv(Money a, Money b) {
        if (a.amount().signum() <= 0) {
            return 0;
        }
        return a.amount().divide(b.amount(), 0, RoundingMode.FLOOR).longValueExact();
    }

    /** Largest q in [0, max] with ok(q), assuming ok holds for all q up to some point and fails after it. */
    private static long largest(java.util.function.LongPredicate ok, long max) {
        long lo = 0;
        long hi = max;
        while (lo < hi) {
            long mid = lo + (hi - lo + 1) / 2;
            if (ok.test(mid)) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }
}
