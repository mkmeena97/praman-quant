package dev.pramanquant.backtest;

import dev.pramanquant.config.ConfigHasher;
import dev.pramanquant.config.CostProperties;
import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.PromotionProperties;
import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.data.BatchFailures;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketDataLoader;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.strategy.StrategyCatalog;
import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Command-line job: validate a strategy family. First the look-ahead check on every variant that will be run (a
 * failure stops everything: no result of a leaking strategy is ever shown). Then the base run with its Monte
 * Carlo, stability, every grid variant over the whole period, walk-forward, the deflated Sharpe over all variants
 * ever tried, and the promotion gate. Every run is logged as a variant; the report is printed and stored.
 */
@Component
@Order(135)
@ConditionalOnProperty("praman.validate.run")
class ValidationJob implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ValidationJob.class);
    private static final String[] CONFIG_FILES = {"config/costs.yaml", "config/plans.yaml", "config/risk.yaml",
            "config/universe.yaml", "config/promotion.yaml"};

    private final MarketDataLoader loader;
    private final BacktestRunStore store;
    private final VariantLog variants;
    private final ConfigHasher hasher;
    private final BatchFailures failures;
    private final CostModel costs;
    private final PlanProperties plans;
    private final RiskProperties risk;
    private final GuardProperties guardProps;
    private final PromotionProperties promotion;
    private final String family;
    private final LocalDate from;
    private final LocalDate to;
    private final Money capital;
    private final int trainYears;
    private final int sampleDays;
    private final String codeVersion;

    ValidationJob(MarketDataLoader loader, BacktestRunStore store, VariantLog variants, ConfigHasher hasher,
            BatchFailures failures, CostProperties costProps, PlanProperties plans, RiskProperties risk,
            GuardProperties guardProps, PromotionProperties promotion,
            @Value("${praman.validate.run}") String family,
            @Value("${praman.validate.from:2016-04-01}") LocalDate from,
            @Value("${praman.validate.to:9999-12-31}") LocalDate to,
            @Value("${praman.validate.capital:50000}") String capital,
            @Value("${praman.validate.train-years:4}") int trainYears,
            @Value("${praman.validate.lookahead-days:100}") int sampleDays,
            @Value("${praman.backtest.code-version:unknown}") String codeVersion,
            @Value("${praman.broker:}") String broker) {
        this.loader = loader;
        this.store = store;
        this.variants = variants;
        this.hasher = hasher;
        this.failures = failures;
        this.costs = CostModel.select(costProps, broker);
        this.plans = plans;
        this.risk = risk;
        this.guardProps = guardProps;
        this.promotion = promotion;
        this.family = family;
        this.from = from;
        this.to = to;
        this.capital = Money.of(capital);
        this.trainYears = trainYears;
        this.sampleDays = sampleDays;
        this.codeVersion = codeVersion;
    }

    @Override
    public void run(ApplicationArguments args) {
        Variant base = StrategyCatalog.defaults(family);  // fails fast on an unknown family
        long t0 = System.currentTimeMillis();
        MarketData data = loader.load();
        LocalDate lastDay = data.calendar().day(data.calendar().size() - 1);
        LocalDate end = to.isAfter(lastDay) ? lastDay : to;
        StringBuilder hashes = new StringBuilder();
        for (String f : CONFIG_FILES) {
            hashes.append(f).append('=').append(hasher.sha256(f)).append('\n');
        }
        hashes.append("broker=").append(costs.broker()).append('\n');  // same files, other broker: other inputs
        long id = variants.startValidation(family, codeVersion, BacktestRunStore.sha256(hashes.toString()),
                store.dataFingerprint());
        log.info("Validation {} of '{}' from {} to {} with {}, charges of {} (code {})", id, family, from, end,
                BacktestSummary.rs(capital), costs.broker(), codeVersion);

        // 1. Look-ahead: the base variant on many days, every grid variant on some
        int fromDay = data.calendar().ceilingIndex(from);
        List<Variant> toCheck = new ArrayList<>(List.of(base));
        StrategyCatalog.grid(family).stream().filter(v -> !v.equals(base)).forEach(toCheck::add);
        LookAheadCheck.Result lookAhead = null;
        List<String> leaks = new ArrayList<>();
        int checked = 0;
        for (Variant v : toCheck) {
            int days = v.equals(base) ? sampleDays : Math.max(10, sampleDays / 5);
            LookAheadCheck.Result r = LookAheadCheck.run(data, d -> StrategyCatalog.create(v), fromDay, days, 2026);
            checked += r.daysChecked();
            r.differences().forEach(d -> leaks.add(v.id() + " " + d));
        }
        lookAhead = new LookAheadCheck.Result(checked, List.copyOf(leaks));
        log.info("Validation: look-ahead check {} on {} strategy-days", lookAhead.passed() ? "passed" : "FAILED", checked);
        if (!lookAhead.passed()) {
            leaks.stream().limit(10).forEach(l -> log.error("Validation: look-ahead: {}", l));
            String report = "REFUSED: the strategy gives different signals when the future is removed, so it reads"
                    + " data it could not have had. No result is reported.\n" + String.join("\n", leaks);
            variants.finishValidation(id, "REFUSED", report);
            failures.add("validation", List.of("look-ahead found in '" + family + "': " + leaks.get(0)));
            return;
        }

        Validation v = new Validation(data, new TradePlanner(plans), new PositionSizer(risk, costs), costs,
                new EngineRules(risk.maxOrderPctOfDailyTradedValue(), 20), capital, loader.indexCloses("Nifty 50"),
                promotion, new RiskGuard(risk, guardProps));
        List<Validation.Run> all = new ArrayList<>();
        Validation.Run baseRun = v.run(base, "base", from, end);
        all.add(baseRun);
        double[] basePnl = baseRun.closed().stream().mapToDouble(t -> t.netPnl().amount().doubleValue()).toArray();
        Stats.MonteCarlo baseMc = basePnl.length == 0 ? null
                : Stats.monteCarloDrawdown(basePnl, capital.amount().doubleValue(), 1000, 2026);
        log.info("Validation: base run done; stability next");
        List<Validation.Run> stability = v.stability(base, from, end);
        all.addAll(stability);
        List<Validation.Run> grid = StrategyCatalog.grid(family).stream().map(g -> v.run(g, "grid", from, end)).toList();
        all.addAll(grid);
        log.info("Validation: stability and grid done; walk-forward next");
        List<Validation.Window> windows = v.walkForward(family, trainYears, from, end);
        windows.forEach(w -> {
            all.addAll(w.candidates());
            all.add(w.test());
        });
        all.forEach(r -> variants.log(id, r, " +brakes(risk v" + risk.version() + ")"));
        int trials = variants.distinctVariants(family);
        List<Validation.Run> comparable = new ArrayList<>(grid);
        comparable.add(baseRun);
        comparable.addAll(stability);
        Validation.OutOfSample oos = v.outOfSample(windows, trials, comparable, 2026);
        List<Validation.GateRow> gate = v.gate(lookAhead, oos, baseRun, stability);
        String verdict = Validation.verdict(gate);
        String setup = "capital " + BacktestSummary.rs(capital) + ", charges of " + costs.broker();
        List<String> lines = ValidationReport.lines(family, setup, lookAhead, baseRun, baseMc, stability, grid,
                windows, trainYears, oos, gate, verdict);
        lines.forEach(l -> log.info("Validation result: {}", l));
        variants.finishValidation(id, verdict, String.join("\n", lines));
        log.info("Validation {} finished in {} s: {} backtests, verdict {}", id,
                (System.currentTimeMillis() - t0) / 1000, all.size(), verdict);
    }
}
