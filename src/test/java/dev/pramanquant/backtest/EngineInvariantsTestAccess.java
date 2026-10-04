package dev.pramanquant.backtest;

import dev.pramanquant.market.MarketData;

/** Lets tests in other packages use the random markets of EngineInvariantsTest. */
public final class EngineInvariantsTestAccess {

    private EngineInvariantsTestAccess() {}

    public static MarketData randomMarket(long seed) {
        return EngineInvariantsTest.randomMarket(seed);
    }
}
