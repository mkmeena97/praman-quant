/**
 * The market condition on each day, from the Nifty 50 alone and only from data up to that day: trend (above or
 * below its 200-day average) and volatility (recent daily swings above or below their usual level). Used to check
 * that a strategy's profit does not all come from one kind of market, and later as a model input.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Regime")
package dev.pramanquant.regime;
