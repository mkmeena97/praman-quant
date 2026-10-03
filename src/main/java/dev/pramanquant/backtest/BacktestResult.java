package dev.pramanquant.backtest;

import java.util.List;
import java.util.Map;

/**
 * @param trades closed trades in exit order, then positions still open at the end ({@link ExitReason#OPEN_AT_END})
 * @param equity one point per trading day
 * @param noTradeReasons how often each reason stopped a candidate
 * @param signals how many candidates the strategy proposed
 */
public record BacktestResult(List<Trade> trades, List<EquityPoint> equity, Map<String, Integer> noTradeReasons,
        int signals) {}
