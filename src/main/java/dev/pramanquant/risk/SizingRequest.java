package dev.pramanquant.risk;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;

/**
 * Everything sizing needs to know about one candidate and the portfolio at the decision time.
 *
 * @param equity cash plus open positions at the latest close
 * @param cash cash not already set aside for other orders
 * @param openRisk total loss if every open position and pending order hit its stop
 * @param openPositions open positions plus pending entries
 * @param averageTradedValue the stock's average daily traded value (rupees), for the liquidity cap
 * @param sizeFactor scales the quantity after every limit (1 = full size, 0.5 = half size from a drawdown brake
 *     or a correlated holding); the cost and open-risk checks then run on the final quantity
 */
public record SizingRequest(TradePlan plan, Money equity, Money cash, Money openRisk, int openPositions,
        double averageTradedValue, BigDecimal sizeFactor) {

    public SizingRequest(TradePlan plan, Money equity, Money cash, Money openRisk, int openPositions,
            double averageTradedValue) {
        this(plan, equity, cash, openRisk, openPositions, averageTradedValue, BigDecimal.ONE);
    }
}
