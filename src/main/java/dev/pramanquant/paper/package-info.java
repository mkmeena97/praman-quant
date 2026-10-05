/**
 * Paper trading: every day, the picks for the next session are worked out by the same engine, plans, sizing and
 * costs as every backtest, written down when issued and never changed. What happened to them is replayed from the
 * prices on every run and checked against what was issued. No money moves; this collects unseen evidence.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Paper trading")
package dev.pramanquant.paper;
