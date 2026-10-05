package dev.pramanquant.paper;

import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.backtest.EquityPoint;
import dev.pramanquant.backtest.ExitReason;
import dev.pramanquant.backtest.Trade;
import dev.pramanquant.money.Money;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The daily paper-trading report in plain words, and the check that the replay of the account matches what was
 * issued. Pure: everything it needs is passed in.
 */
final class PaperReport {

    private PaperReport() {}

    /** What the replay did with each issued pick, and any replay entry that was never issued. */
    record Check(int filled, int notFilled, List<String> neverIssued, List<String> quantityDiffers) {

        boolean clean() {
            return neverIssued.isEmpty() && quantityDiffers.isEmpty();
        }
    }

    static Check check(List<Trade> replay, List<IssuedPick> issued, LocalDate lastDay, Set<LocalDate> runDays) {
        Map<String, IssuedPick> byKey = new HashMap<>();
        issued.forEach(p -> byKey.put(p.signalDate() + " " + p.symbol(), p));
        int filled = 0;
        List<String> never = new ArrayList<>();
        List<String> differs = new ArrayList<>();
        for (Trade t : replay) {
            LocalDate d = t.plan().signalDate();
            IssuedPick p = byKey.remove(d + " " + t.symbol());
            if (p == null) {
                never.add(t.symbol() + " (decided " + d + (runDays.contains(d) ? ")"
                        : ", a day the report was not run, so it was never issued)"));
            } else if (p.quantity() != t.entryQuantity()) {
                differs.add(t.symbol() + " (decided " + d + "): issued " + p.quantity() + " shares, replay "
                        + t.entryQuantity());
                filled++;
            } else {
                filled++;
            }
        }
        // Issued before today and not in the replay: the open was above the price limit (or below the stop)
        int notFilled = (int) byKey.values().stream().filter(p -> p.signalDate().isBefore(lastDay)).count();
        return new Check(filled, notFilled, never, differs);
    }

    static List<String> lines(PaperAccount a, LocalDate lastDay, BacktestResult r, List<IssuedPick> today,
            Check check, Function<String, Money> lastClose, Double niftyReturnPct, String description) {
        List<String> out = new ArrayList<>();
        out.add("PAPER TRADING, account '" + a.name() + "': " + a.variant() + ", " + rs(a.capital()) + ", charges of "
                + a.broker() + ", started " + a.startDate() + ". No real money.");
        out.add("Rule: " + description);
        out.add("");
        LocalDate next = addWeekdays(lastDay, 1);
        out.add("1. Picks for the next session (decided after the close of " + lastDay + "; next open about " + next
                + ")");
        if (today.isEmpty()) {
            out.add("   No picks today.");
            String why = topReasons(r.noTradeReasons());
            if (!why.isEmpty()) {
                out.add("   (Candidates turned down since the account started, most common first: " + why + ")");
            }
        }
        int i = 1;
        for (IssuedPick p : today) {
            out.add(String.format("   %d. BUY %d shares of %s (about %s) at the open, only if the opening price is at"
                    + " most %s and above %s.", i++, p.quantity(), p.symbol(), rs(p.entryHigh().times(p.quantity())),
                    rs(p.entryHigh()), rs(p.stop())));
            out.add("      Then sell if it reaches " + rs(p.target()) + " (target) or falls to " + rs(p.stop())
                    + " (stop); otherwise sell at the open after " + p.holdDays() + " trading days (about "
                    + addWeekdays(next, p.holdDays()) + ").");
        }
        out.add("");
        out.add("2. Open paper positions after the close of " + lastDay);
        if (r.holdings().isEmpty()) {
            out.add("   None.");
        }
        for (BacktestResult.Holding h : r.holdings()) {
            Money close = lastClose.apply(h.symbol());
            String move = close == null || h.entryPrice().amount().signum() == 0 ? ""
                    : String.format(" (%+.1f%%)", 100 * (close.amount().doubleValue()
                            / h.entryPrice().amount().doubleValue() - 1));
            out.add("   " + h.symbol() + ": " + h.quantity() + " shares bought " + h.entryDate() + " at "
                    + rs(h.entryPrice()) + ", last close " + (close == null ? "-" : rs(close)) + move + "; stop "
                    + rs(h.stop()) + ", target " + rs(h.target()) + ", day " + h.daysHeld() + " of "
                    + h.maxHoldingDays() + (h.sellAtNextOpen() == null ? ""
                            : ". SELL at the next open: " + (h.sellAtNextOpen() == ExitReason.TIME_LIMIT
                                    ? "time limit reached" : "corporate event ahead")));
        }
        out.add("");
        List<Trade> closed = r.trades().stream().filter(t -> t.exitReason() != ExitReason.OPEN_AT_END)
                .sorted(Comparator.comparing(Trade::exitDate).reversed()).toList();
        out.add("3. Closed paper trades (" + closed.size() + ", newest first)");
        if (closed.isEmpty()) {
            out.add("   None yet.");
        }
        Money total = Money.ZERO;
        int won = 0;
        for (Trade t : closed) {
            total = total.plus(t.netPnl());
            won += t.netPnl().amount().signum() > 0 ? 1 : 0;
        }
        closed.stream().limit(15).forEach(t -> out.add("   " + t.symbol() + ": bought " + t.entryDate() + " at "
                + rs(t.entryPrice()) + ", sold " + t.exitDate() + " at " + rs(t.exitPrice()) + " ("
                + t.exitReason().name().toLowerCase().replace('_', ' ') + "), result after charges "
                + (t.netPnl().amount().signum() >= 0 ? "+" : "") + rs(t.netPnl())));
        if (!closed.isEmpty()) {
            out.add(String.format("   Together: %d of %d won, result after charges %s", won, closed.size(), rs(total)));
        }
        out.add("");
        EquityPoint last = r.equity().get(r.equity().size() - 1);
        double ret = 100 * (last.equity().amount().doubleValue() / a.capital().amount().doubleValue() - 1);
        out.add(String.format("4. Account: started with %s on %s, now %s (%+.1f%%, open positions at the last close)%s",
                rs(a.capital()), a.startDate(), rs(last.equity()), ret,
                niftyReturnPct == null ? "" : String.format("; Nifty 50 over the same days %+.1f%%", niftyReturnPct)));
        out.add("");
        out.add("5. Honesty check: " + check.filled() + " issued picks were bought in the replay, " + check.notFilled()
                + " were not (the open was above the price limit or below the stop).");
        if (check.clean()) {
            out.add("   Every replayed purchase matches a pick that was written down before it happened.");
        } else {
            out.add("   WARNING: the replay differs from what was issued. Either the data or the code changed since,"
                    + " or the report was not run every day. Results below this line are not clean evidence.");
            check.neverIssued().forEach(s -> out.add("   Bought in the replay but never issued: " + s));
            check.quantityDiffers().forEach(s -> out.add("   Different quantity: " + s));
        }
        return out;
    }

    /** The date n weekdays after d (holidays not known in advance, hence "about"). */
    static LocalDate addWeekdays(LocalDate d, int n) {
        LocalDate x = d;
        int left = n;
        while (left > 0) {
            x = x.plusDays(1);
            if (x.getDayOfWeek() != DayOfWeek.SATURDAY && x.getDayOfWeek() != DayOfWeek.SUNDAY) {
                left--;
            }
        }
        return x;
    }

    private static String topReasons(Map<String, Integer> reasons) {
        return reasons.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(3)
                .map(e -> e.getKey() + " " + e.getValue()).reduce((x, y) -> x + "; " + y).orElse("");
    }

    static String rs(Money m) {
        return String.format("Rs %,.2f", m.amount());
    }
}
