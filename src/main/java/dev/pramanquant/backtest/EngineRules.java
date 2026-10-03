package dev.pramanquant.backtest;

import java.math.BigDecimal;

/**
 * Fill-simulation rules that are not part of a strategy.
 *
 * @param maxFillPctOfDayValue an entry fills at most this percentage of that day's traded value
 * @param noTradingWriteOffDays a held stock that does not trade for this many trading days is written off at zero
 */
public record EngineRules(BigDecimal maxFillPctOfDayValue, int noTradingWriteOffDays) {}
