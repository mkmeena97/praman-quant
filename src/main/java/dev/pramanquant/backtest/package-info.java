/**
 * The event-driven backtest engine. It steps through trading days; at each close the strategy sees only the
 * point-in-time view, and orders fill at the next session's open with the cost model and pessimistic fill rules.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Backtest")
package dev.pramanquant.backtest;
