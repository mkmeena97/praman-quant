package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Plain-language summary of a run: money, risk, trade statistics, and the benchmark over the same days. */
public final class BacktestSummary {

    private BacktestSummary() {}

    /** "Rs 9,507.45": plain ASCII, so it reads correctly in any console. */
    static String rs(Money m) {
        return String.format("Rs %,.2f", m.amount());
    }

    public static List<String> lines(String strategy, BacktestMetrics m, BacktestResult r) {
        List<String> out = new ArrayList<>();
        out.add("Backtest " + strategy + ": " + m.first() + " to " + m.last() + String.format(" (%.1f years)", m.years()));
        out.add("Money: started with " + rs(m.start()) + ", ended with " + rs(m.end()) + String.format(
                " (%+.1f%% in total, %+.1f%% a year), after all charges and slippage, before tax",
                m.totalReturnPct(), m.cagrPct()));
        if (m.benchmarkReturnPct() != null) {
            out.add(String.format("Benchmark Nifty 50 over the same days: %+.1f%% in total, %+.1f%% a year (price only,"
                    + " no dividends, no costs)", m.benchmarkReturnPct(), m.benchmarkCagrPct()));
        }
        out.add(String.format("Worst fall from a peak: %.1f%% (lowest point %s). Average open positions: %.2f",
                m.maxDrawdownPct(), m.maxDrawdownDate(), m.averagePositions()));
        out.add("Trades: " + m.closedTrades() + " closed, " + m.openTrades() + " still open at the end."
                + " Candidates proposed: " + r.signals());
        out.addAll(PlainWords.lines(m, r, ""));
        if (m.closedTrades() > 0) {
            out.add(String.format("Won %d of %d (%.0f%%). Profit factor (gross wins / gross losses): %s."
                    + " Average per trade: %s", m.won(), m.closedTrades(), m.winRatePct(),
                    m.profitFactor() == null ? "no losses" : m.profitFactor().toPlainString(), rs(m.averagePerTrade())));
        }
        out.add("Where the money went: the rule's own price moves " + rs(m.beforeCosts()) + ", slippage -"
                + rs(m.slippage()) + ", charges -" + rs(m.charges()) + ", net " + rs(m.net())
                + " (dividends received, included above: " + rs(m.dividends()) + ")");
        if (!r.trades().isEmpty()) {
            out.add("Position size: median " + rs(m.medianPosition()) + ", smallest tenth below "
                    + rs(m.tenthPercentilePosition()));
        }
        out.add("How trades ended: " + m.exitReasons());
        out.add("Why candidates were not traded:");
        r.noTradeReasons().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> out.add(String.format("  %7d  %s", e.getValue(), e.getKey())));
        return out;
    }
}
