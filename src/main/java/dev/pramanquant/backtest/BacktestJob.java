package dev.pramanquant.backtest;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketDataLoader;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.strategy.BreakoutStrategy;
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
 * Command-line job: run one strategy through the backtest engine on the imported history and print a summary.
 * With praman.backtest.out-dir set, the trades and the daily equity are also written as CSV files.
 */
@Component
@Order(130)  // after imports (110-115), adjusted prices (117) and the universe (120)
@ConditionalOnProperty("praman.backtest.run")
class BacktestJob implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BacktestJob.class);

    private final MarketDataLoader loader;
    private final CostModel costs;
    private final CostProperties costProps;
    private final PlanProperties plans;
    private final RiskProperties risk;
    private final String strategyName;
    private final LocalDate from;
    private final LocalDate to;
    private final Money capital;
    private final String outDir;

    BacktestJob(MarketDataLoader loader, CostModel costs, CostProperties costProps, PlanProperties plans,
            RiskProperties risk,
            @Value("${praman.backtest.run}") String strategyName,
            @Value("${praman.backtest.from:2016-04-01}") LocalDate from,
            @Value("${praman.backtest.to:9999-12-31}") LocalDate to,
            @Value("${praman.backtest.capital:50000}") String capital,
            @Value("${praman.backtest.out-dir:}") String outDir) {
        this.loader = loader;
        this.costs = costs;
        this.costProps = costProps;
        this.plans = plans;
        this.risk = risk;
        this.strategyName = strategyName;
        this.from = from;
        this.to = to;
        this.capital = Money.of(capital);
        this.outDir = outDir;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        Strategy strategy = switch (strategyName) {
            case BreakoutStrategy.NAME -> new BreakoutStrategy();
            default -> throw new IllegalArgumentException("unknown strategy '" + strategyName + "'; known: "
                    + BreakoutStrategy.NAME);
        };
        MarketData data = loader.load();
        LocalDate end = to.isAfter(data.calendar().day(data.calendar().size() - 1))
                ? data.calendar().day(data.calendar().size() - 1) : to;
        BacktestSettings settings = new BacktestSettings(from, end, capital);
        log.info("Backtest starting: {} from {} to {} with {}, costs: {}, risk profile: {} (config versions: risk {},"
                + " costs {}, plans {})", strategy.name(), from, end, BacktestSummary.rs(capital), costs.broker(),
                risk.profile(), risk.version(), costProps.version(), plans.version());
        long t0 = System.currentTimeMillis();
        BacktestResult result = new BacktestEngine(data, strategy, new TradePlanner(plans),
                new PositionSizer(risk, costs), costs,
                new EngineRules(risk.maxOrderPctOfDailyTradedValue(), 20)).run(settings);
        log.info("Backtest finished in {} s", (System.currentTimeMillis() - t0) / 1000);
        for (String line : BacktestSummary.lines(strategy.name(), settings, result, loader.indexCloses("Nifty 50"))) {
            log.info("Backtest result: {}", line);
        }
        if (!outDir.isBlank()) {
            write(Path.of(outDir), result);
        }
    }

    private void write(Path dir, BacktestResult r) throws IOException {
        Files.createDirectories(dir);
        Path trades = dir.resolve("backtest-trades.csv");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(trades, StandardCharsets.UTF_8))) {
            w.println("symbol,rule,signal_date,entry_date,entry_qty,entry_price,buy_charges,stop,target,exit_date,"
                    + "exit_qty,exit_price,sell_charges,dividends,exit_reason,days_held,net_pnl");
            for (Trade t : r.trades()) {
                var p = t.plan();
                w.println(String.join(",", t.symbol(), p.rule(), p.signalDate().toString(), t.entryDate().toString(),
                        Long.toString(t.entryQuantity()), plain(t.entryPrice()), plain(t.buyCharges()), plain(p.stop()),
                        plain(p.target()), t.exitDate().toString(), Long.toString(t.exitQuantity()),
                        plain(t.exitPrice()), plain(t.sellCharges()), plain(t.dividends()), t.exitReason().name(),
                        Integer.toString(t.daysHeld()), plain(t.netPnl())));
            }
        }
        Path equity = dir.resolve("backtest-equity.csv");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(equity, StandardCharsets.UTF_8))) {
            w.println("date,cash,holdings,equity,positions");
            for (EquityPoint e : r.equity()) {
                w.println(e.date() + "," + plain(e.cash()) + "," + plain(e.holdings()) + "," + plain(e.equity()) + ","
                        + e.positions());
            }
        }
        log.info("Backtest files written: {} and {}", trades, equity);
    }

    private static String plain(Money m) {
        return m.amount().toPlainString();
    }
}
