package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

/** Plain-language summary of a run: money, risk, trade statistics, and the benchmark over the same days. */
public final class BacktestSummary {

    private BacktestSummary() {}

    /** "Rs 9,507.45": plain ASCII, so it reads correctly in any console. */
    static String rs(Money m) {
        return String.format("Rs %,.2f", m.amount());
    }

    public static List<String> lines(String strategy, BacktestSettings settings, BacktestResult r,
            NavigableMap<java.time.LocalDate, BigDecimal> benchmark) {
        List<String> out = new ArrayList<>();
        List<EquityPoint> eq = r.equity();
        EquityPoint first = eq.get(0);
        EquityPoint last = eq.get(eq.size() - 1);
        Money start = settings.capital();
        Money end = last.equity();
        double years = ChronoUnit.DAYS.between(first.date(), last.date()) / 365.25;
        double totalReturn = end.amount().doubleValue() / start.amount().doubleValue() - 1;
        double cagr = years > 0 ? Math.pow(1 + totalReturn, 1 / years) - 1 : 0;

        double peak = start.amount().doubleValue();
        double maxDd = 0;
        java.time.LocalDate ddDate = first.date();
        for (EquityPoint p : eq) {
            double v = p.equity().amount().doubleValue();
            peak = Math.max(peak, v);
            if (1 - v / peak > maxDd) {
                maxDd = 1 - v / peak;
                ddDate = p.date();
            }
        }
        double avgPositions = eq.stream().mapToInt(EquityPoint::positions).average().orElse(0);

        List<Trade> closed = r.trades().stream().filter(t -> t.exitReason() != ExitReason.OPEN_AT_END).toList();
        Money wins = Money.ZERO;
        Money losses = Money.ZERO;
        Money charges = Money.ZERO;
        Money dividends = Money.ZERO;
        int won = 0;
        Map<ExitReason, Integer> reasons = new EnumMap<>(ExitReason.class);
        List<BigDecimal> positionSizes = new ArrayList<>();
        for (Trade t : r.trades()) {
            positionSizes.add(t.entryPrice().times(t.entryQuantity()).amount());
            charges = charges.plus(t.buyCharges()).plus(t.sellCharges());
            dividends = dividends.plus(t.dividends());
            reasons.merge(t.exitReason(), 1, Integer::sum);
        }
        for (Trade t : closed) {
            if (t.netPnl().compareTo(Money.ZERO) > 0) {
                wins = wins.plus(t.netPnl());
                won++;
            } else {
                losses = losses.plus(t.netPnl());
            }
        }
        out.add("Backtest " + strategy + ": " + first.date() + " to " + last.date() + String.format(" (%.1f years)", years));
        out.add("Money: started with " + rs(start) + ", ended with " + rs(end) + String.format(
                " (%+.1f%% in total, %+.1f%% a year), after all charges and slippage, before tax", totalReturn * 100,
                cagr * 100));
        var b0 = benchmark.ceilingEntry(first.date());
        var b1 = benchmark.floorEntry(last.date());
        if (b0 != null && b1 != null && b1.getKey().isAfter(b0.getKey())) {
            double bRet = b1.getValue().doubleValue() / b0.getValue().doubleValue() - 1;
            double bCagr = years > 0 ? Math.pow(1 + bRet, 1 / years) - 1 : 0;
            out.add(String.format("Benchmark Nifty 50 over the same days: %+.1f%% in total, %+.1f%% a year (price only,"
                    + " no dividends, no costs)", bRet * 100, bCagr * 100));
        }
        out.add(String.format("Worst fall from a peak: %.1f%% (lowest point %s). Average open positions: %.2f",
                maxDd * 100, ddDate, avgPositions));
        out.add("Trades: " + closed.size() + " closed, " + (r.trades().size() - closed.size()) + " still open at the end."
                + " Candidates proposed: " + r.signals());
        if (!closed.isEmpty()) {
            BigDecimal pf = losses.amount().signum() == 0 ? null
                    : wins.amount().divide(losses.amount().abs(), 2, RoundingMode.HALF_UP);
            Money net = wins.plus(losses);
            out.add(String.format("Won %d of %d (%.0f%%). Profit factor (gross wins / gross losses): %s."
                    + " Average per trade: %s", won, closed.size(), 100.0 * won / closed.size(),
                    pf == null ? "no losses" : pf.toPlainString(),
                    rs(Money.of(net.amount().divide(BigDecimal.valueOf(closed.size()), 2, RoundingMode.HALF_UP)))));
        }
        Money allPnl = Money.ZERO;
        for (Trade t : r.trades()) {
            allPnl = allPnl.plus(t.netPnl());
        }
        out.add("Result of all trades: " + rs(allPnl.plus(charges)) + " before charges (slippage included), "
                + rs(charges) + " charges, " + rs(allPnl) + " net. Dividends received: " + rs(dividends));
        if (!positionSizes.isEmpty()) {
            positionSizes.sort(null);
            out.add("Position size: median " + rs(Money.of(positionSizes.get(positionSizes.size() / 2)))
                    + ", smallest tenth below " + rs(Money.of(positionSizes.get(positionSizes.size() / 10)))
                    + ". Charges on a typical buy and sell: about " + rs(Money.of(charges.amount().divide(
                            BigDecimal.valueOf(r.trades().size()), 2, RoundingMode.HALF_UP))));
        }
        out.add("How trades ended: " + reasons);
        out.add("Why candidates were not traded:");
        r.noTradeReasons().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> out.add(String.format("  %7d  %s", e.getValue(), e.getKey())));
        return out;
    }
}
