package dev.pramanquant.backtest;

import dev.pramanquant.config.ConfigHasher;
import dev.pramanquant.config.CostProperties;
import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.config.UniverseProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketDataLoader;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.strategy.StrategyCatalog;
import dev.pramanquant.strategy.Strategy;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Command-line job: run one strategy through the backtest engine on the imported history, print a summary and
 * save the run with its inputs (code version, config hashes, data fingerprint) and a hash of its result. If an
 * earlier run had exactly the same inputs, the two result hashes are compared: they must be equal.
 * With praman.backtest.out-dir set, the trades and the daily equity are also written as CSV files.
 */
@Component
@Order(130)  // after imports (110-115), adjusted prices (117) and the universe (120)
@ConditionalOnProperty("praman.backtest.run")
class BacktestJob implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BacktestJob.class);
    private static final String[] CONFIG_FILES =
            {"config/costs.yaml", "config/plans.yaml", "config/risk.yaml", "config/universe.yaml"};

    private final MarketDataLoader loader;
    private final BacktestRunStore store;
    private final ConfigHasher hasher;
    private final CostModel costs;
    private final CostProperties costProps;
    private final PlanProperties plans;
    private final RiskProperties risk;
    private final GuardProperties guardProps;
    private final UniverseProperties universe;
    private final String strategyName;
    private final LocalDate from;
    private final LocalDate to;
    private final Money capital;
    private final String outDir;
    private final String codeVersion;

    BacktestJob(MarketDataLoader loader, BacktestRunStore store, ConfigHasher hasher,
            CostProperties costProps, PlanProperties plans, RiskProperties risk, GuardProperties guardProps,
            UniverseProperties universe,
            @Value("${praman.backtest.run}") String strategyName,
            @Value("${praman.backtest.from:2016-04-01}") LocalDate from,
            @Value("${praman.backtest.to:9999-12-31}") LocalDate to,
            @Value("${praman.backtest.capital:50000}") String capital,
            @Value("${praman.backtest.out-dir:}") String outDir,
            @Value("${praman.backtest.code-version:unknown}") String codeVersion,
            @Value("${praman.broker:}") String broker) {
        this.loader = loader;
        this.store = store;
        this.hasher = hasher;
        this.costs = CostModel.select(costProps, broker);
        this.costProps = costProps;
        this.plans = plans;
        this.risk = risk;
        this.guardProps = guardProps;
        this.universe = universe;
        this.strategyName = strategyName;
        this.from = from;
        this.to = to;
        this.capital = Money.of(capital);
        this.outDir = outDir;
        this.codeVersion = codeVersion;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        // "breakout-55d" or "momentum": the family's default variant
        Strategy strategy = StrategyCatalog.create(StrategyCatalog.defaults(strategyName.split("-")[0]));
        MarketData data = loader.load();
        LocalDate lastDay = data.calendar().day(data.calendar().size() - 1);
        LocalDate end = to.isAfter(lastDay) ? lastDay : to;
        BacktestSettings settings = new BacktestSettings(from, end, capital);
        String versions = "costs " + costProps.version() + " (" + costs.broker() + "), plans " + plans.version()
                + ", risk " + risk.version() + ", universe " + universe.version();
        StringBuilder hashes = new StringBuilder();
        for (String f : CONFIG_FILES) {
            hashes.append(f).append('=').append(hasher.sha256(f)).append('\n');
        }
        hashes.append("broker=").append(costs.broker()).append('\n');  // same files, other broker: other inputs
        BacktestRunStore.Inputs inputs = new BacktestRunStore.Inputs(strategy.name(), from, end,
                capital.amount(), codeVersion, versions, BacktestRunStore.sha256(hashes.toString()), lastDay,
                store.dataFingerprint());
        log.info("Backtest starting: {} from {} to {} with {}, costs: {}, risk profile: {}, code {}, config {}",
                strategy.name(), from, end, BacktestSummary.rs(capital), costs.broker(), risk.profile(), codeVersion,
                versions);

        long t0 = System.currentTimeMillis();
        BacktestResult result = new BacktestEngine(data, strategy, new TradePlanner(plans),
                new PositionSizer(risk, costs), costs,
                new EngineRules(risk.maxOrderPctOfDailyTradedValue(), 20), new RiskGuard(risk, guardProps))
                .run(settings);
        log.info("Backtest finished in {} s", (System.currentTimeMillis() - t0) / 1000);

        BacktestMetrics metrics = BacktestMetrics.of(settings, result, loader.indexCloses("Nifty 50"));
        for (String line : BacktestSummary.lines(strategy.name(), metrics, result)) {
            log.info("Backtest result: {}", line);
        }

        String resultHash = BacktestRecords.resultHash(result);
        BacktestRunStore.Earlier earlier = store.earlierWithSameInputs(inputs);
        long id = store.save(inputs, metrics, result, resultHash);
        if (earlier == null) {
            log.info("Backtest saved as run {} (result hash {}). No earlier run had exactly these inputs.", id,
                    resultHash.substring(0, 12));
        } else if (earlier.resultHash().equals(resultHash)) {
            log.info("Backtest saved as run {}. Reproducible: identical result to run {} with the same inputs.", id,
                    earlier.id());
        } else {
            log.error("Backtest saved as run {}. NOT REPRODUCIBLE: run {} had the same inputs but a different result."
                    + " Something in the engine is not deterministic; do not trust either run until this is fixed.",
                    id, earlier.id());
        }
        if (codeVersion.endsWith("+changes") || codeVersion.equals("unknown")) {
            log.warn("Backtest code version is '{}': the run cannot be tied to one exact commit.", codeVersion);
        }
        if (!outDir.isBlank()) {
            write(Path.of(outDir), result);
        }
    }

    private void write(Path dir, BacktestResult r) throws IOException {
        Files.createDirectories(dir);
        Path trades = dir.resolve("backtest-trades.csv");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(trades, StandardCharsets.UTF_8))) {
            w.println(BacktestRecords.TRADE_HEADER);
            r.trades().forEach(t -> w.println(BacktestRecords.line(t)));
        }
        Path equity = dir.resolve("backtest-equity.csv");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(equity, StandardCharsets.UTF_8))) {
            w.println(BacktestRecords.EQUITY_HEADER);
            r.equity().forEach(e -> w.println(BacktestRecords.line(e)));
        }
        log.info("Backtest files written: {} and {}", trades, equity);
    }
}
