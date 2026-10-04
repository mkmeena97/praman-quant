package dev.pramanquant.backtest;

import dev.pramanquant.backtest.Validation.GateRow;
import dev.pramanquant.backtest.Validation.Run;
import dev.pramanquant.backtest.Validation.Window;
import java.util.ArrayList;
import java.util.List;

/** The validation report in plain words, one line per entry, for the log and the validation_run table. */
final class ValidationReport {

    private ValidationReport() {}

    static List<String> lines(String family, String setup, LookAheadCheck.Result lookAhead, Run base,
            Stats.MonteCarlo baseMc, List<Run> stability, List<Run> grid, List<Window> windows, int trainYears, Validation.OutOfSample oos,
            List<GateRow> gate, String verdict) {
        List<String> out = new ArrayList<>();
        out.add("VALIDATION of strategy family '" + family + "' (" + setup + ")");
        out.add("");
        out.add(String.format("1. Look-ahead check: %s. On %d sampled days the signals were the same with and without"
                + " the data after that day.", lookAhead.passed() ? "PASS" : "FAIL", lookAhead.daysChecked()));
        out.add("");
        out.add("2. Base variant " + base.variant().id() + ", " + base.from() + " to " + base.to() + ":");
        out.add(String.format("   %s, %d trades, profit factor %s, Sharpe %s, worst fall %.1f%%",
                signedPct(base.metrics().totalReturnPct()), base.metrics().closedTrades(), pf(base),
                Validation.fmt(base.sharpe()), base.metrics().maxDrawdownPct()));
        out.add("   Where the money went: the rule's own price moves " + BacktestSummary.rs(base.metrics().beforeCosts())
                + ", slippage -" + BacktestSummary.rs(base.metrics().slippage()) + ", charges -"
                + BacktestSummary.rs(base.metrics().charges()) + ", net " + BacktestSummary.rs(base.metrics().net()));
        out.addAll(PlainWords.lines(base.metrics(), base.result(), "   "));
        if (baseMc != null) {
            out.add(String.format("   Same trades in 1,000 random orders: worst fall median %.1f%%, 95th percentile"
                    + " %.1f%%, worst %.1f%%; %.0f%% of orders lose half the money at some point.",
                    baseMc.medianMaxDrawdown() * 100, baseMc.p95MaxDrawdown() * 100, baseMc.worstMaxDrawdown() * 100,
                    baseMc.shareOfRunsLosingHalf() * 100));
        }
        out.add("");
        out.add("3. Stability: each setting moved 20% down and up, same period");
        out.add(row("   variant", "trades", "return", "Sharpe", "PF"));
        out.add(row("   " + base.variant().id() + " (base)", base));
        stability.forEach(r -> out.add(row("   " + r.variant().id(), r)));
        out.add("");
        out.add("4. Every walk-forward variant over the whole period (for reference; these count as trials)");
        grid.forEach(r -> out.add(row("   " + r.variant().id(), r)));
        out.add("");
        out.add("5. Walk-forward: choose the best variant on the " + (trainYears == 1 ? "year" : trainYears + " years")
                + " before, then test it on a year it has not seen");
        out.add(String.format("   %-6s %-44s %9s %6s | %6s %9s %6s", "test", "chosen on training years",
                "train Shp", "PF", "trades", "return", "PF"));
        for (Window w : windows) {
            out.add(String.format("   %-6d %-44s %9s %6s | %6d %9s %6s", w.testYear(), w.chosen().variant().id(),
                    Validation.fmt(w.chosen().sharpe()), pf(w.chosen()), w.test().metrics().closedTrades(),
                    signedPct(w.test().metrics().totalReturnPct()), pf(w.test())));
        }
        out.add(String.format("   All test years together: %d trades, net Rs %,.0f, profit factor %s, Sharpe %s"
                + " (Nifty 50 %s), deflated Sharpe %s after %d variants tried", oos.trades(), oos.net(),
                Validation.fmt(oos.profitFactor()), Validation.fmt(oos.sharpe()), Validation.fmt(oos.niftySharpe()),
                Validation.fmt(oos.deflatedSharpe()), oos.trials()));
        dev.pramanquant.money.Money raw = dev.pramanquant.money.Money.ZERO;
        dev.pramanquant.money.Money slip = dev.pramanquant.money.Money.ZERO;
        dev.pramanquant.money.Money chg = dev.pramanquant.money.Money.ZERO;
        for (Window w : windows) {
            raw = raw.plus(w.test().metrics().beforeCosts());
            slip = slip.plus(w.test().metrics().slippage());
            chg = chg.plus(w.test().metrics().charges());
        }
        out.add("   Where the money went in the test years: the rule's own price moves " + BacktestSummary.rs(raw)
                + ", slippage -" + BacktestSummary.rs(slip) + ", charges -" + BacktestSummary.rs(chg) + ".");
        out.add("   (If the first figure is positive, the rule does find something, and its costs are what lose: fewer,"
                + " longer trades may rescue it. If it is negative, the idea itself does not work here.)");
        out.add("");
        out.add("6. Test-year trades by market condition on the signal day (Nifty 50 trend and volatility)");
        out.add(String.format("   %-30s %7s %12s %6s", "condition", "trades", "net (Rs)", "PF"));
        oos.byRegime().forEach((reg, st) -> out.add(String.format("   %-30s %7d %,12.0f %6s", reg.plain(), st.trades(),
                st.net(), Validation.fmt(st.profitFactor()))));
        out.add("");
        out.add("7. Promotion gate (config/promotion.yaml)");
        for (GateRow g : gate) {
            out.add(String.format("   %-13s %-56s required %-30s actual %s", "[" + g.status().name().replace('_', ' ')
                    + "]", g.check(), g.required(), g.actual()));
        }
        out.add("");
        out.add("VERDICT: " + verdict + switch (verdict) {
            case "PROMOTE" -> ": every check passes; the strategy may move to paper trading.";
            case "NOT YET" -> ": nothing failed, but some checks cannot be run yet (see above).";
            default -> ": at least one check failed; do not trade this strategy.";
        });
        return out;
    }

    private static String row(String name, String trades, String ret, String sharpe, String pf) {
        return String.format("%-50s %7s %9s %7s %6s", name, trades, ret, sharpe, pf);
    }

    private static String row(String name, Run r) {
        return row(name, String.valueOf(r.metrics().closedTrades()), signedPct(r.metrics().totalReturnPct()),
                Validation.fmt(r.sharpe()), pf(r));
    }

    private static String pf(Run r) {
        return r.metrics().profitFactor() == null ? (r.metrics().closedTrades() == 0 ? "-" : "no loss")
                : r.metrics().profitFactor().toPlainString();
    }

    private static String signedPct(double v) {
        return String.format("%+.1f%%", v);
    }
}
