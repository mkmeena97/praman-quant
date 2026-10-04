package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A run described the way an investor thinks about it: how many picks a month, how many held at once, what a
 * typical pick looked like and what it cost, and one real pick written out as the system would have given it.
 */
final class PlainWords {

    /** The typical (median) pick: amount invested, round-trip charges plus slippage, that cost as a percentage. */
    record Typical(Money invested, Money friction, BigDecimal frictionPct, int daysHeld) {}

    private PlainWords() {}

    static List<String> lines(BacktestMetrics m, BacktestResult r, String indent) {
        List<String> out = new ArrayList<>();
        List<Trade> closed = r.trades().stream().filter(t -> t.exitReason() != ExitReason.OPEN_AT_END).toList();
        if (closed.isEmpty()) {
            out.add(indent + "In plain words: no pick was completed in this period.");
            return out;
        }
        int maxHeld = r.equity().stream().mapToInt(EquityPoint::positions).max().orElse(0);
        double months = m.years() * 12;
        out.add(indent + String.format("In plain words: %d picks in %.1f years is about %.1f new picks a month. At most"
                + " %d stocks were held at the same time (%.1f on average); when one was sold, its money went into the"
                + " next pick.", closed.size(), m.years(), months > 0 ? closed.size() / months : 0, maxHeld,
                m.averagePositions()));
        Typical t = typical(closed);
        Money allFriction = m.charges().plus(m.slippage());
        out.add(indent + "A typical pick (the median): " + BacktestSummary.rs(t.invested()) + " invested, held "
                + t.daysHeld() + " trading days, " + BacktestSummary.rs(t.friction())
                + " lost to charges and slippage on the way in and out = " + t.frictionPct().toPlainString()
                + "% of the amount. The price had to rise that much before the pick made a single rupee.");
        out.add(indent + "Over all picks, charges and slippage took " + BacktestSummary.rs(allFriction) + String.format(
                " = %.0f%% of the money started with.", 100 * allFriction.amount().doubleValue()
                        / m.start().amount().doubleValue()));
        Trade ex = example(closed);
        out.add(indent + "One real pick, as the system would have given it: " + example(ex));
        return out;
    }

    static Typical typical(List<Trade> closed) {
        List<Money> invested = new ArrayList<>();
        List<Money> friction = new ArrayList<>();
        List<BigDecimal> pct = new ArrayList<>();
        List<Integer> days = new ArrayList<>();
        for (Trade t : closed) {
            Money in = t.entryPrice().times(t.entryQuantity());
            Money f = t.buyCharges().plus(t.sellCharges()).plus(t.slippage());
            invested.add(in);
            friction.add(f);
            pct.add(f.amount().multiply(BigDecimal.valueOf(100)).divide(in.amount(), 2, RoundingMode.HALF_UP));
            days.add(t.daysHeld());
        }
        invested.sort(null);
        friction.sort(null);
        pct.sort(null);
        days.sort(null);
        int mid = closed.size() / 2;
        return new Typical(invested.get(mid), friction.get(mid), pct.get(mid), days.get(mid));
    }

    /** The closed trade with the median amount invested (earliest on a tie), so the example is typical. */
    static Trade example(List<Trade> closed) {
        List<Trade> sorted = closed.stream()
                .sorted(Comparator.comparing((Trade t) -> t.entryPrice().times(t.entryQuantity()).amount())
                        .thenComparing(Trade::entryDate).thenComparing(Trade::symbol))
                .toList();
        return sorted.get(sorted.size() / 2);
    }

    static String example(Trade t) {
        var p = t.plan();
        String outcome = switch (t.exitReason()) {
            case TARGET, TARGET_GAP -> "it reached the target";
            case STOP, STOP_GAP -> "it fell to the stop";
            case TIME_LIMIT -> "neither price was reached in time";
            case CORPORATE_EVENT -> "it was sold before a corporate event";
            case NO_TRADING -> "trading stopped and it was written off";
            case OPEN_AT_END -> "it is still open";
        };
        return p.symbol() + ", decided after the close on " + p.signalDate() + ": buy " + t.entryQuantity()
                + " shares the next morning if the price is at most " + BacktestSummary.rs(p.entryHigh())
                + "; sell at " + BacktestSummary.rs(p.target()) + " (target) or " + BacktestSummary.rs(p.stop())
                + " (stop), otherwise after " + p.maxHoldingDays() + " trading days. What happened: bought at "
                + BacktestSummary.rs(t.entryPrice()) + " on " + t.entryDate() + "; " + outcome + ", sold at "
                + BacktestSummary.rs(t.exitPrice()) + " on " + t.exitDate() + "; result after all charges "
                + (t.netPnl().amount().signum() >= 0 ? "+" : "") + BacktestSummary.rs(t.netPnl()) + ".";
    }
}
