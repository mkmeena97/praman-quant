package dev.pramanquant.risk;

import dev.pramanquant.money.Money;

/**
 * The quantity to buy, with the loss if the stop is hit and the loss if the stock gaps through the stop, both
 * including all charges and slippage. A quantity of 0 comes with the limit that stopped the trade.
 */
public record Sizing(long quantity, Money lossAtStop, Money gapLoss, String limitingRule) {

    public static Sizing none(String reason) {
        return new Sizing(0, Money.ZERO, Money.ZERO, reason);
    }
}
