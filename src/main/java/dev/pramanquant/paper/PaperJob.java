package dev.pramanquant.paper;

import dev.pramanquant.backtest.BacktestEngine;
import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.backtest.BacktestSettings;
import dev.pramanquant.backtest.EngineRules;
import dev.pramanquant.config.CostProperties;
import dev.pramanquant.config.PlanProperties;
import dev.pramanquant.config.GuardProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketDataLoader;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlanner;
import dev.pramanquant.risk.PositionSizer;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.strategy.ResultsSurpriseStrategy;
import dev.pramanquant.strategy.StrategyCatalog;
import dev.pramanquant.strategy.StrategyCatalog.Variant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.NavigableMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Command-line job: the daily paper-trading run. Opens the account on its first run (rule variant, capital and
 * broker are fixed from then on), replays the account from its start with the same engine as every backtest,
 * writes down the picks for the next session (the first issue of a day stands), checks the replay against every
 * pick issued before, and prints and stores the report.
 */
@Component
@Order(140)  // after imports (110-117), the universe (120), backtests and validations (130-135)
@ConditionalOnProperty("praman.paper.run")
class PaperJob implements ApplicationRunner {

    private static final java.time.format.DateTimeFormatter READABLE =
            java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.ENGLISH);

    private static final Logger log = LoggerFactory.getLogger(PaperJob.class);

    private final MarketDataLoader loader;
    private final PaperBook book;
    private final CostProperties costProps;
    private final PlanProperties plans;
    private final RiskProperties risk;
    private final GuardProperties guardProps;
    private final String accountName;
    private final String family;
    private final Money capital;
    private final String broker;
    private final String codeVersion;

    PaperJob(MarketDataLoader loader, PaperBook book, CostProperties costProps, PlanProperties plans,
            RiskProperties risk, GuardProperties guardProps,
            @Value("${praman.paper.run}") String accountName,
            @Value("${praman.paper.strategy:results}") String family,
            @Value("${praman.paper.capital:50000}") String capital,
            @Value("${praman.broker:zerodha}") String broker,
            @Value("${praman.backtest.code-version:unknown}") String codeVersion) {
        this.loader = loader;
        this.book = book;
        this.costProps = costProps;
        this.plans = plans;
        this.risk = risk;
        this.guardProps = guardProps;
        this.accountName = accountName.isBlank() ? "main" : accountName;  // one name, or several joined with +
        this.family = family.split("-")[0];
        this.capital = Money.of(capital);
        this.broker = broker.isBlank() ? "zerodha" : broker;
        this.codeVersion = codeVersion;
    }

    @Override
    public void run(ApplicationArguments args) {
        MarketData data = loader.load();
        boolean first = true;
        boolean failed = false;
        for (String name : accountName.split("[,;+]")) {
            if (name.isBlank()) {
                continue;
            }
            if (!first) {
                log.info("Paper: ");
                log.info("Paper: ----------------------------------------------------------------");
            }
            first = false;
            try {
                runAccount(name.trim(), data);
            } catch (RuntimeException e) {
                // One account failing must not stop the others; the run still ends with an error
                log.error("Paper account '{}' failed: {}", name.trim(), e.toString(), e);
                failed = true;
            }
        }
        if (failed) {
            throw new IllegalStateException("a paper account failed; see the error above");
        }
    }

    private void runAccount(String accountName, MarketData data) {
        int lastIndex = data.calendar().size() - 1;
        LocalDate lastDay = data.calendar().day(lastIndex);

        PaperAccount account = book.account(accountName).orElseGet(() -> {
            Variant v = StrategyCatalog.defaults(family);
            CostModel costs = CostModel.select(costProps, broker);  // fails on an unknown broker before opening
            // A new account uses today's portfolio brakes; it keeps them from then on
            PaperAccount a = new PaperAccount(accountName, v.family(), v.id(), PaperAccount.params(v), capital,
                    costs.broker(), lastDay, codeVersion, risk.version());
            book.open(a);
            log.info("Paper account '{}' opened: {}, {}, charges of {}, first picks after the close of {}",
                    a.name(), a.variant(), PaperReport.rs(a.capital()), a.broker(), lastDay);
            return a;
        });
        if (!account.family().equals(family) || account.capital().compareTo(capital) != 0) {
            log.warn("Paper account '{}' keeps its own settings ({}, {}); the strategy or capital given now is ignored."
                    + " Open a new account name to try something else.", account.name(), account.variant(),
                    PaperReport.rs(account.capital()));
        }

        Variant variant = account.ruleVariant();
        CostModel costs = CostModel.select(costProps, account.broker());
        BacktestResult r = new BacktestEngine(data, StrategyCatalog.create(variant), new TradePlanner(plans),
                new PositionSizer(risk, costs), costs, new EngineRules(risk.maxOrderPctOfDailyTradedValue(), 20),
                account.brakes() ? new RiskGuard(risk, guardProps) : RiskGuard.OFF)
                .run(new BacktestSettings(account.startDate(), lastDay, account.capital()), true);
        if (account.brakes() && account.riskVersion() != risk.version()) {
            log.warn("Paper account '{}' was opened under risk rules version {}; risk.yaml is now version {}. If the"
                    + " brakes changed, the evidence check may report differences.", account.name(),
                    account.riskVersion(), risk.version());
        }

        // Picks only count if they are written down before the next session can open: 9:15 on the next weekday
        // (a holiday only moves the open later, so this deadline is never too generous)
        java.time.LocalDateTime deadline = PaperReport.addWeekdays(lastDay, 1).atTime(9, 15);
        boolean late = !java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata")).isBefore(deadline);
        List<IssuedPick> todays = r.nextSession().stream().map(o -> new IssuedPick(lastDay, o.plan().symbol(),
                o.quantity(), o.plan().entryHigh(), o.plan().stop(), o.plan().target(), o.plan().maxHoldingDays()))
                .toList();
        boolean fresh = book.issue(account.name(), lastDay, late ? List.of() : todays, variant.id(), codeVersion);
        // What counts is the first run of the day: if it was late, nothing was recorded for this day
        boolean firstRunLate = fresh ? late : !book.timelyDays(account.name()).contains(lastDay);
        List<IssuedPick> all = book.picks(account.name());
        List<IssuedPick> issuedToday = firstRunLate ? todays
                : all.stream().filter(p -> p.signalDate().equals(lastDay)).toList();
        if (!fresh) {
            log.info("Picks for {} were already issued earlier today; they stand as first written.", lastDay);
        }

        PaperReport.Check check = PaperReport.check(r.trades(), all.stream()
                .filter(p -> p.signalDate().isBefore(lastDay)).toList(), lastDay, book.timelyDays(account.name()));
        MarketView view = data.viewAt(lastIndex);
        List<String> lines = PaperReport.lines(account, lastDay, r, issuedToday, firstRunLate, check,
                s -> view.history(s).map(h -> Money.of(h.lastClose())).orElse(null),
                niftyReturn(account.startDate(), lastDay), description(variant));
        lines.forEach(l -> log.info("Paper: {}", l));
        if (fresh) {
            book.saveRun(account.name(), lastDay, codeVersion, String.join("\n", lines), late);
            // One alert per account and day: the first run of the day, the one whose picks stand
            PaperAlert.send(PaperAlert.text(account, lastDay, r.nextSession(), !late, check));
        }

        // The dashboard's view (replaced on every run). Display only: a failure here never affects the picks.
        try {
            Set<String> issuedSymbols = issuedToday.stream().map(IssuedPick::symbol).collect(Collectors.toSet());
            Map<String, String> why = explanations(variant, view, data.calendar());
            String snapshot = PaperSnapshot.build(new PaperSnapshot.Context(account, description(variant), lastDay,
                    OffsetDateTime.now(ZoneId.of("Asia/Kolkata")), !firstRunLate, issuedSymbols, check,
                    s -> view.history(s).map(h -> Money.of(h.lastClose())).orElse(null), loader.indexCloses("Nifty 50"),
                    s -> why.getOrDefault(s, "The rule " + variant.id() + " proposed it."), costs), r);
            book.saveSnapshot(account.name(), lastDay, snapshot);
        } catch (RuntimeException e) {
            log.warn("Dashboard snapshot for '{}' not saved: {}", account.name(), e.toString());
        }
    }

    /** Why each of today's candidates qualified, in plain words, from the same measurement the rule used. */
    private static Map<String, String> explanations(Variant v, MarketView view, TradingCalendar calendar) {
        Map<String, String> out = new HashMap<>();
        if (!v.family().equals(ResultsSurpriseStrategy.FAMILY)) {
            return out;
        }
        for (ResultsSurpriseStrategy.Surprise m : ResultsSurpriseStrategy.measure(view)) {
            LocalDate news = calendar.day(m.firstSession());
            LocalDate before = calendar.day(m.lastCloseBefore());
            out.put(m.symbol(), String.format("Its quarterly results became public before the open of %s. From the"
                    + " last close before the news (%s) to %s it moved %+.1f%%, while the average top-500 stock moved"
                    + " %+.1f%%: %.1f percentage points better, above the rule's minimum of %.0f.", READABLE.format(news),
                    READABLE.format(before), READABLE.format(view.date()),
                    100 * m.move(), 100 * m.average(), 100 * m.surprise(), v.params().get("surprise")));
        }
        return out;
    }

    private Double niftyReturn(LocalDate from, LocalDate to) {
        NavigableMap<LocalDate, BigDecimal> nifty = loader.indexCloses("Nifty 50");
        var a = nifty.floorEntry(from);
        var b = nifty.floorEntry(to);
        return a == null || b == null ? null : 100 * (b.getValue().doubleValue() / a.getValue().doubleValue() - 1);
    }

    private static String description(Variant v) {
        if (v.family().equals("results")) {
            return String.format("buy a stock whose quarterly results made it beat the average top-500 stock by more"
                    + " than %.0f%% over the two sessions after the news; hold up to %.0f trading days.",
                    v.params().get("surprise"), v.params().get("hold"));
        }
        return v.id();
    }
}
