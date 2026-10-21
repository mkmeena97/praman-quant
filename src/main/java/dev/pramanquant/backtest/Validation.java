package dev.pramanquant.backtest;

import dev.pramanquant.config.PromotionProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Planner;
import dev.pramanquant.regime.Regime;
import dev.pramanquant.regime.RegimeClassifier;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.risk.Sizer;
import dev.pramanquant.strategy.StrategyCatalog;
import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Map;
import java.util.List;
import java.util.NavigableMap;
import java.util.stream.DoubleStream;

/**
 * Judges a strategy family the way the roadmap's "Backtesting and validation" section asks: walk-forward (choose
 * the variant on past years only, test it on the next year), stability (every setting moved 20%), a Monte Carlo
 * of trade order, the deflated Sharpe ratio over all variants tried, and the promotion gate. Pure computation on
 * {@link MarketData}; the look-ahead check runs before this, in the job.
 */
public final class Validation {

    /** One backtest of one variant over one period. */
    public record Run(Variant variant, String purpose, LocalDate from, LocalDate to, BacktestResult result,
            BacktestMetrics metrics, double[] daily) {

        public double sharpe() {
            return Stats.annualisedSharpe(daily);
        }

        public double dailySharpe() {
            return Stats.sharpe(daily);
        }

        List<Trade> closed() {
            return result.trades().stream().filter(t -> t.exitReason() != ExitReason.OPEN_AT_END).toList();
        }

        double closedNet() {
            return closed().stream().mapToDouble(t -> t.netPnl().amount().doubleValue()).sum();
        }
    }

    /** One walk-forward step: the variant chosen on the training years and its result on the test year. */
    public record Window(int testYear, Run chosen, Run test, List<Run> candidates) {}

    /** Test-year trades that started in one market condition. */
    public record RegimeStats(int trades, double net, Double profitFactor) {}

    /** Everything measured on the walk-forward test years together. */
    public record OutOfSample(int trades, Double profitFactor, Double trainingProfitFactor, int positiveYears,
            int years, double sharpe, double deflatedSharpe, int trials, Stats.MonteCarlo monteCarlo,
            double niftySharpe, double net, Map<Regime, RegimeStats> byRegime) {}

    public enum Status { PASS, FAIL, NOT_CHECKED }

    public record GateRow(String check, String required, String actual, Status status) {}

    private final MarketData data;
    private final Planner planner;
    private final Sizer sizer;
    private final CostModel costs;
    private final EngineRules rules;
    private final Money capital;
    private final NavigableMap<LocalDate, BigDecimal> nifty;
    private final PromotionProperties gate;
    private Regime[] regimes;

    private final RiskGuard guard;

    public Validation(MarketData data, Planner planner, Sizer sizer, CostModel costs, EngineRules rules,
            Money capital, NavigableMap<LocalDate, BigDecimal> nifty, PromotionProperties gate) {
        this(data, planner, sizer, costs, rules, capital, nifty, gate, RiskGuard.OFF);
    }

    public Validation(MarketData data, Planner planner, Sizer sizer, CostModel costs, EngineRules rules,
            Money capital, NavigableMap<LocalDate, BigDecimal> nifty, PromotionProperties gate, RiskGuard guard) {
        this.guard = guard;
        this.data = data;
        this.planner = planner;
        this.sizer = sizer;
        this.costs = costs;
        this.rules = rules;
        this.capital = capital;
        this.nifty = nifty;
        this.gate = gate;
    }

    public Run run(Variant v, String purpose, LocalDate from, LocalDate to) {
        BacktestSettings settings = new BacktestSettings(from, to, capital);
        BacktestResult r = new BacktestEngine(data, StrategyCatalog.create(v), planner, sizer, costs, rules,
                guard).run(settings);
        return new Run(v, purpose, from, to, r, BacktestMetrics.of(settings, r, nifty), Stats.dailyReturns(r.equity()));
    }

    /** The base variant and each setting moved down and up by 20%, over the same period. */
    public List<Run> stability(Variant base, LocalDate from, LocalDate to) {
        return StrategyCatalog.perturbations(base, 0.2).stream().map(v -> run(v, "stability", from, to)).toList();
    }

    /**
     * For each test year from the first year after {@code trainYears} full years of data: run every grid variant
     * on the training years before it, keep the one with the best Sharpe, and run only that one on the test year.
     */
    public List<Window> walkForward(String family, int trainYears, LocalDate from, LocalDate to) {
        List<Window> out = new ArrayList<>();
        for (int year = from.getYear() + trainYears; year <= to.getYear(); year++) {
            LocalDate trainFrom = max(from, LocalDate.of(year - trainYears, 1, 1));
            LocalDate trainTo = LocalDate.of(year - 1, 12, 31);
            LocalDate testFrom = LocalDate.of(year, 1, 1);
            LocalDate testTo = min(to, LocalDate.of(year, 12, 31));
            if (testFrom.isAfter(testTo)) {
                break;
            }
            List<Run> candidates = StrategyCatalog.grid(family).stream()
                    .map(v -> run(v, "walk-forward-train", trainFrom, trainTo)).toList();
            Run chosen = candidates.stream()
                    .max(Comparator.comparingDouble(r -> Double.isNaN(r.sharpe()) ? Double.NEGATIVE_INFINITY : r.sharpe()))
                    .orElseThrow();
            out.add(new Window(year, chosen, run(chosen.variant(), "walk-forward-test", testFrom, testTo), candidates));
        }
        return out;
    }

    /**
     * @param trials every distinct variant of this family ever tried (from the variant log, this run included)
     * @param comparable full-period runs of different variants, whose spread of Sharpe ratios sets how high the
     *     best of them would be by luck alone
     */
    public OutOfSample outOfSample(List<Window> windows, int trials, List<Run> comparable, long seed) {
        List<Trade> oosTrades = new ArrayList<>();
        List<Trade> isTrades = new ArrayList<>();
        List<double[]> returns = new ArrayList<>();
        List<double[]> niftyReturns = new ArrayList<>();
        int positive = 0;
        for (Window w : windows) {
            oosTrades.addAll(w.test().closed());
            isTrades.addAll(w.chosen().closed());
            returns.add(w.test().daily());
            niftyReturns.add(niftyReturns(w.test().from(), w.test().to()));
            if (!w.test().closed().isEmpty() && w.test().closedNet() > 0) {
                positive++;
            }
        }
        double[] daily = concat(returns);
        double sr = Stats.sharpe(daily);
        double[] srs = comparable.stream().mapToDouble(Run::dailySharpe).filter(x -> !Double.isNaN(x)).toArray();
        double variance = srs.length > 1 ? Math.pow(Stats.stdev(srs), 2) : 0;
        double dsr = Double.isNaN(sr) ? Double.NaN
                : Stats.deflatedSharpe(sr, daily.length, Stats.skewness(daily), Stats.kurtosis(daily), trials, variance);
        double[] pnl = oosTrades.stream().mapToDouble(t -> t.netPnl().amount().doubleValue()).toArray();
        Stats.MonteCarlo mc = pnl.length == 0 ? null
                : Stats.monteCarloDrawdown(pnl, capital.amount().doubleValue(), 1000, seed);
        Map<Regime, List<Trade>> grouped = new EnumMap<>(Regime.class);
        for (Trade t : oosTrades) {
            grouped.computeIfAbsent(regimeOn(t.plan().signalDate()), k -> new ArrayList<>()).add(t);
        }
        Map<Regime, RegimeStats> byRegime = new EnumMap<>(Regime.class);
        grouped.forEach((reg, ts) -> byRegime.put(reg, new RegimeStats(ts.size(),
                ts.stream().mapToDouble(t -> t.netPnl().amount().doubleValue()).sum(), profitFactor(ts))));
        return new OutOfSample(oosTrades.size(), profitFactor(oosTrades), profitFactor(isTrades), positive,
                windows.size(), Stats.annualisedSharpe(daily), dsr, trials, mc,
                Stats.annualisedSharpe(concat(niftyReturns)), DoubleStream.of(pnl).sum(), byRegime);
    }

    /** The market condition at the close of a trading day, from the Nifty history up to that day only. */
    public Regime regimeOn(LocalDate date) {
        if (regimes == null) {
            regimes = new Regime[data.calendar().size()];
            for (int c = 0; c < regimes.length; c++) {
                regimes[c] = RegimeClassifier.classify(data.viewAt(c).niftyCloses());
            }
        }
        int c = data.calendar().indexOf(date);
        return c < 0 ? Regime.UNKNOWN : regimes[c];
    }

    /** The promotion gate, one row per roadmap criterion. */
    public List<GateRow> gate(LookAheadCheck.Result lookAhead, OutOfSample oos, Run base, List<Run> stability) {
        List<GateRow> rows = new ArrayList<>();
        rows.add(new GateRow("No look-ahead (signals identical without future data)",
                "all sampled days", lookAhead.daysChecked() + " days, " + lookAhead.differences().size() + " differ",
                lookAhead.passed() ? Status.PASS : Status.FAIL));
        rows.add(new GateRow("Trades in the test years", ">= " + gate.minTrades(), String.valueOf(oos.trades()),
                status(oos.trades() >= gate.minTrades())));
        rows.add(new GateRow("Profit factor in the test years", ">= " + gate.minProfitFactor(),
                oos.profitFactor() == null ? (oos.trades() > 0 ? "no losing trade" : "no trades")
                        : fmt(oos.profitFactor()),
                oos.profitFactor() == null ? status(oos.trades() > 0 && oos.net() > 0)
                        : status(oos.profitFactor() >= gate.minProfitFactor().doubleValue())));
        double share = oos.years() == 0 ? 0 : (double) oos.positiveYears() / oos.years();
        rows.add(new GateRow("Test years with a profit after costs", ">= " + pct(gate.minShareOfPositiveYears()),
                oos.positiveYears() + " of " + oos.years(),
                status(oos.years() > 0 && share >= gate.minShareOfPositiveYears().doubleValue())));
        rows.add(new GateRow("Worst fall, 95th percentile of 1,000 reshuffles",
                "<= " + gate.maxMonteCarloDrawdownPct() + "%",
                oos.monteCarlo() == null ? "no trades" : String.format("%.1f%%", oos.monteCarlo().p95MaxDrawdown() * 100),
                oos.monteCarlo() == null ? Status.FAIL : status(oos.monteCarlo().p95MaxDrawdown() * 100
                        <= gate.maxMonteCarloDrawdownPct().doubleValue())));
        rows.add(new GateRow("Sharpe ratio in the test years", ">= " + gate.minSharpe(), fmt(oos.sharpe()),
                status(oos.sharpe() >= gate.minSharpe().doubleValue())));
        rows.add(new GateRow("Deflated Sharpe (" + oos.trials() + " variants tried so far)",
                ">= " + gate.minDeflatedSharpe(), fmt(oos.deflatedSharpe()),
                status(oos.deflatedSharpe() >= gate.minDeflatedSharpe().doubleValue())));
        if (oos.profitFactor() == null || oos.trainingProfitFactor() == null || oos.trainingProfitFactor() <= 0) {
            rows.add(new GateRow("Test-year profit factor vs training years", ">= " + pct(gate.minOosToIsProfitFactor()),
                    "cannot compare (a side has no losing trade)", Status.NOT_CHECKED));
        } else {
            double ratio = oos.profitFactor() / oos.trainingProfitFactor();
            rows.add(new GateRow("Test-year profit factor vs training years", ">= " + pct(gate.minOosToIsProfitFactor()),
                    String.format("%s / %s = %.0f%%", fmt(oos.profitFactor()), fmt(oos.trainingProfitFactor()),
                            ratio * 100), status(ratio >= gate.minOosToIsProfitFactor().doubleValue())));
        }
        double baseSharpe = base.sharpe();
        double worst = stability.stream().mapToDouble(Run::sharpe).map(x -> Double.isNaN(x) ? Double.NEGATIVE_INFINITY : x)
                .min().orElse(baseSharpe);
        double floor = baseSharpe * (1 - gate.maxStabilitySharpeDrop().doubleValue());
        rows.add(new GateRow("Stability: every setting moved 20%",
                "Sharpe stays above " + pct(BigDecimal.ONE.subtract(gate.maxStabilitySharpeDrop())) + " of the base",
                String.format("base %s, worst %s", fmt(baseSharpe), fmt(worst)),
                status(baseSharpe > 0 && worst >= floor)));
        rows.add(new GateRow("Beats buying the Nifty 50, risk-adjusted", "Sharpe above the Nifty's",
                String.format("%s vs Nifty %s", fmt(oos.sharpe()), fmt(oos.niftySharpe())),
                status(oos.sharpe() > oos.niftySharpe())));
        rows.add(regimeRow(oos));
        return rows;
    }

    /**
     * The profit must not depend on one kind of market: after removing the trades of the most profitable market
     * condition, the rest must still not lose money. Not checked if most trades started before there was enough
     * Nifty history to know the condition.
     */
    static GateRow regimeRow(OutOfSample oos) {
        String name = "No single market condition makes all the profit";
        String required = "profit without the best condition >= 0";
        int unknown = oos.byRegime().getOrDefault(Regime.UNKNOWN, new RegimeStats(0, 0, null)).trades();
        if (oos.trades() == 0 || unknown * 2 > oos.trades()) {
            return new GateRow(name, required, "not enough market history for these trades", Status.NOT_CHECKED);
        }
        Map.Entry<Regime, RegimeStats> best = oos.byRegime().entrySet().stream()
                .max(Comparator.comparingDouble(e -> e.getValue().net())).orElseThrow();
        double without = oos.net() - Math.max(0, best.getValue().net());
        return new GateRow(name, required, String.format("Rs %,.0f in total, Rs %,.0f without '%s'", oos.net(), without,
                best.getKey().plain()), status(oos.net() > 0 && without >= 0));
    }

    /** REJECT if any check fails; NOT YET if some cannot be checked yet; PROMOTE only if all pass. */
    public static String verdict(List<GateRow> rows) {
        if (rows.stream().anyMatch(r -> r.status() == Status.FAIL)) {
            return "REJECT";
        }
        return rows.stream().anyMatch(r -> r.status() == Status.NOT_CHECKED) ? "NOT YET" : "PROMOTE";
    }

    double[] niftyReturns(LocalDate from, LocalDate to) {
        List<BigDecimal> closes = new ArrayList<>(nifty.subMap(from, true, to, true).values());
        double[] r = new double[Math.max(0, closes.size() - 1)];
        for (int i = 1; i < closes.size(); i++) {
            r[i - 1] = closes.get(i).doubleValue() / closes.get(i - 1).doubleValue() - 1;
        }
        return r;
    }

    static Double profitFactor(List<Trade> trades) {
        double wins = 0;
        double losses = 0;
        for (Trade t : trades) {
            double p = t.netPnl().amount().doubleValue();
            if (p > 0) {
                wins += p;
            } else {
                losses -= p;
            }
        }
        return losses > 0 ? wins / losses : null;
    }

    private static double[] concat(List<double[]> parts) {
        return parts.stream().flatMapToDouble(DoubleStream::of).toArray();
    }

    private static Status status(boolean ok) {
        return ok ? Status.PASS : Status.FAIL;
    }

    static String fmt(Double d) {
        return d == null || d.isNaN() ? "n/a" : d.isInfinite() ? (d > 0 ? "inf" : "-inf") : String.format("%.2f", d);
    }

    private static String pct(BigDecimal fraction) {
        return fraction.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
