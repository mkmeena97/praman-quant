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

    /**
     * What the replay did with each issued pick. {@code notInTime}: replay purchases decided on a day without a
     * timely report (missed, or run after the next open could have started); they are not evidence, but nothing is
     * wrong. {@code changed}: purchases decided on a day with a timely report that differ from what was written
     * down (not issued at all, or another quantity); that means the data or the code changed since.
     */
    record Check(int evidence, int notFilled, List<String> notInTime, List<String> changed) {

        boolean clean() {
            return changed.isEmpty();
        }
    }

    static Check check(List<Trade> replay, List<IssuedPick> issued, LocalDate lastDay, Set<LocalDate> timelyDays) {
        Map<String, IssuedPick> byKey = new HashMap<>();
        issued.forEach(p -> byKey.put(p.signalDate() + " " + p.symbol(), p));
        int evidence = 0;
        List<String> notInTime = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        for (Trade t : replay) {
            LocalDate d = t.plan().signalDate();
            if (!timelyDays.contains(d)) {
                notInTime.add(t.symbol() + " (decided " + d + ")");
                byKey.remove(d + " " + t.symbol());
                continue;
            }
            IssuedPick p = byKey.remove(d + " " + t.symbol());
            if (p == null) {
                changed.add(t.symbol() + " (decided " + d + "): bought in the replay but never issued");
            } else if (p.quantity() != t.entryQuantity()) {
                changed.add(t.symbol() + " (decided " + d + "): issued " + p.quantity() + " shares, replay "
                        + t.entryQuantity());
            } else {
                evidence++;
            }
        }
        // Issued before today and not in the replay: the open was above the price limit (or below the stop)
        int notFilled = (int) byKey.values().stream().filter(p -> p.signalDate().isBefore(lastDay)).count();
        return new Check(evidence, notFilled, notInTime, changed);
    }

    static List<String> lines(PaperAccount a, LocalDate lastDay, BacktestResult r, List<IssuedPick> today,
            boolean late, Check check, Function<String, Money> lastClose, Double niftyReturnPct, String description) {
        List<String> out = new ArrayList<>();
        out.add("PAPER TRADING, account '" + a.name() + "': " + a.variant() + ", " + rs(a.capital()) + ", charges of "
                + a.broker() + ", started " + a.startDate() + ". No real money.");
        out.add("Rule: " + description);
        out.add("Portfolio rules: " + a.riskRules() + ".");
        out.add("");
        LocalDate next = addWeekdays(lastDay, 1);
        out.add("1. Picks for the next trading session after the close of " + lastDay + " (" + next.getDayOfWeek()
                .getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + " " + next
                + " unless that is a holiday)");
        if (late) {
            out.add("   TOO LATE: this report ran after that session could have opened (9:15 on " + next + "). The"
                    + " picks below are shown for information only and are NOT recorded as paper trades. Run"
                    + " -Today in the evening, after NSE publishes the day's files (usually by 7 pm).");
        }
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
        out.add("5. Evidence: " + check.evidence() + " purchases match picks written down before the open; "
                + check.notFilled() + " issued picks were not bought (the open was above the price limit or below the"
                + " stop).");
        if (!check.notInTime().isEmpty()) {
            out.add("   Not evidence (decided on a day without a report in time, so never written down): "
                    + String.join(", ", check.notInTime()));
        }
        if (check.clean()) {
            out.add("   Every purchase decided on a day with a timely report matches what was written down.");
        } else {
            out.add("   WARNING: the replay differs from what was written down, so the data or the code has changed"
                    + " since. These trades are not clean evidence:");
            check.changed().forEach(s -> out.add("   " + s));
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
