package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

/**
 * The numbers that describe a run, computed once and used by both the printed summary and the stored run.
 * Rates are percentages. Closed trades only for win rate and profit factor.
 */
public record BacktestMetrics(LocalDate first, LocalDate last, double years, Money start, Money end,
        double totalReturnPct, double cagrPct, double maxDrawdownPct, LocalDate maxDrawdownDate,
        double averagePositions, Double benchmarkReturnPct, Double benchmarkCagrPct, int closedTrades,
        int openTrades, int won, Double winRatePct, BigDecimal profitFactor, Money averagePerTrade,
        Money beforeCharges, Money charges, Money net, Money dividends, Money slippage, Money medianPosition,
        Money tenthPercentilePosition, Map<ExitReason, Integer> exitReasons) {

    /** The rule's own result: what the trades made before slippage and before charges. */
    public Money beforeCosts() {
        return beforeCharges.plus(slippage);
    }

    public static BacktestMetrics of(BacktestSettings settings, BacktestResult r,
            NavigableMap<LocalDate, BigDecimal> benchmark) {
        List<EquityPoint> eq = r.equity();
        EquityPoint first = eq.get(0);
        EquityPoint last = eq.get(eq.size() - 1);
        Money start = settings.capital();
        double years = ChronoUnit.DAYS.between(first.date(), last.date()) / 365.25;
        double total = last.equity().amount().doubleValue() / start.amount().doubleValue() - 1;
        double cagr = years > 0 && total > -1 ? Math.pow(1 + total, 1 / years) - 1 : total;

        double peak = start.amount().doubleValue();
        double maxDd = 0;
        LocalDate ddDate = first.date();
        for (EquityPoint p : eq) {
            double v = p.equity().amount().doubleValue();
            peak = Math.max(peak, v);
            if (1 - v / peak > maxDd) {
                maxDd = 1 - v / peak;
                ddDate = p.date();
            }
        }
        double avgPositions = eq.stream().mapToInt(EquityPoint::positions).average().orElse(0);

        Double bRet = null;
        Double bCagr = null;
        var b0 = benchmark.ceilingEntry(first.date());
        var b1 = benchmark.floorEntry(last.date());
        if (b0 != null && b1 != null && b1.getKey().isAfter(b0.getKey())) {
            double ret = b1.getValue().doubleValue() / b0.getValue().doubleValue() - 1;
            bRet = ret * 100;
            bCagr = (years > 0 ? Math.pow(1 + ret, 1 / years) - 1 : ret) * 100;
        }

        Money wins = Money.ZERO;
        Money losses = Money.ZERO;
        Money charges = Money.ZERO;
        Money dividends = Money.ZERO;
        Money net = Money.ZERO;
        Money slippage = Money.ZERO;
        int won = 0;
        int closed = 0;
        Map<ExitReason, Integer> reasons = new EnumMap<>(ExitReason.class);
        List<BigDecimal> sizes = new ArrayList<>();
        for (Trade t : r.trades()) {
            sizes.add(t.entryPrice().times(t.entryQuantity()).amount());
            charges = charges.plus(t.buyCharges()).plus(t.sellCharges());
            dividends = dividends.plus(t.dividends());
            net = net.plus(t.netPnl());
            slippage = slippage.plus(t.slippage());
            reasons.merge(t.exitReason(), 1, Integer::sum);
            if (t.exitReason() == ExitReason.OPEN_AT_END) {
                continue;
            }
            closed++;
            if (t.netPnl().compareTo(Money.ZERO) > 0) {
                wins = wins.plus(t.netPnl());
                won++;
            } else {
                losses = losses.plus(t.netPnl());
            }
        }
        sizes.sort(null);
        BigDecimal pf = losses.amount().signum() == 0 ? null
                : wins.amount().divide(losses.amount().abs(), 2, RoundingMode.HALF_UP);
        Money avg = closed == 0 ? Money.ZERO
                : Money.of(wins.plus(losses).amount().divide(BigDecimal.valueOf(closed), 2, RoundingMode.HALF_UP));
        return new BacktestMetrics(first.date(), last.date(), years, start, last.equity(), total * 100, cagr * 100,
                maxDd * 100, ddDate, avgPositions, bRet, bCagr, closed, r.trades().size() - closed, won,
                closed == 0 ? null : 100.0 * won / closed, pf, avg, net.plus(charges), charges, net, dividends, slippage,
                sizes.isEmpty() ? Money.ZERO : Money.of(sizes.get(sizes.size() / 2)),
                sizes.isEmpty() ? Money.ZERO : Money.of(sizes.get(sizes.size() / 10)), reasons);
    }
}
