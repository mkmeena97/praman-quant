package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * @param nextSession buy orders for the session after the last day (only when the run decided on its last day)
 * @param holdings positions still open after the last day, with their current stop and target
 * @param trades closed trades in exit order, then positions still open at the end ({@link ExitReason#OPEN_AT_END})
 * @param equity one point per trading day
 * @param noTradeReasons how often each reason stopped a candidate
 * @param signals how many candidates the strategy proposed
 */
public record BacktestResult(List<Trade> trades, List<EquityPoint> equity, Map<String, Integer> noTradeReasons,
        int signals, List<Order> nextSession, List<Holding> holdings) {

    public BacktestResult(List<Trade> trades, List<EquityPoint> equity, Map<String, Integer> noTradeReasons,
            int signals) {
        this(trades, equity, noTradeReasons, signals, List.of(), List.of());
    }

    /** A buy for the next session's open: the plan (price limit, stop, target, time limit) and the quantity. */
    public record Order(TradePlan plan, long quantity, Money lossAtStop) {}

    /**
     * A position open after the last day. {@code sellAtNextOpen} is set when it must be sold at the next open
     * (its time limit is reached, or a corporate event is coming); otherwise it waits for its stop or target.
     */
    public record Holding(String symbol, LocalDate entryDate, long quantity, Money entryPrice, Money stop,
            Money target, int daysHeld, int maxHoldingDays, ExitReason sellAtNextOpen) {}
}
