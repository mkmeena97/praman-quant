package dev.pramanquant.risk;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;

/**
 * Everything sizing needs to know about one candidate and the portfolio at the decision time.
 *
 * @param equity cash plus open positions at the latest close
 * @param cash cash not already set aside for other orders
 * @param openRisk total loss if every open position and pending order hit its stop
 * @param openPositions open positions plus pending entries
 * @param averageTradedValue the stock's average daily traded value (rupees), for the liquidity cap
 */
public record SizingRequest(TradePlan plan, Money equity, Money cash, Money openRisk, int openPositions,
        double averageTradedValue) {}
