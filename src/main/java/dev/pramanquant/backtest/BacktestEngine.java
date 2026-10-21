package dev.pramanquant.backtest;

import dev.pramanquant.costs.CostModel;
import dev.pramanquant.costs.CostModel.Charges;
import dev.pramanquant.costs.CostModel.Side;
import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketData;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.market.SymbolSeries;
import dev.pramanquant.market.TradingCalendar;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.PlanResult;
import dev.pramanquant.plan.Planner;
import dev.pramanquant.plan.TradePlan;
import dev.pramanquant.regime.Trend;
import dev.pramanquant.risk.RiskGuard;
import dev.pramanquant.risk.Sizer;
import dev.pramanquant.risk.Sizing;
import dev.pramanquant.risk.SizingRequest;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongPredicate;

/**
 * Steps through trading days. Each day, in this order:
 * <ol>
 * <li>Before the open: renames, splits and bonuses (held shares and stops restated), dividends credited.</li>
 * <li>At the open: positions due to be sold are sold; yesterday's planned buys fill if the open is at or below
 *     the top of the entry range and above the stop (never chase a gap).</li>
 * <li>During the day: stop first, then target. A gap through the stop fills at the open, which is worse; if the
 *     low reaches the stop and the high reaches the target on the same day, it counts as a loss.</li>
 * <li>At the close: positions valued at the close; the time limit and announced corporate events schedule a sale
 *     at the next open; the strategy sees the market up to this close and proposes tomorrow's buys.</li>
 * </ol>
 * No fill happens on a day when the high equals the low (locked at a circuit limit, or a single trade). Every
 * fill gets slippage against us and the full charges from the cost model.
 * <p>
 * With a {@link RiskGuard}, the portfolio brakes and market filters are checked at each close before any new
 * trade; they can block new trades or halve them, and a candidate whose returns moved closely with a stock already
 * held or chosen that day (correlation above the limit) is bought at half size.
 */
public final class BacktestEngine {

    private record PendingBuy(TradePlan plan, long quantity, Money lossAtStop) {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final MarketData data;
    private final Strategy strategy;
    private final Planner planner;
    private final Sizer sizer;
    private final CostModel costs;
    private final EngineRules rules;
    private final RiskGuard guard;

    /** Without portfolio brakes ({@link RiskGuard#OFF}). */
    public BacktestEngine(MarketData data, Strategy strategy, Planner planner, Sizer sizer, CostModel costs,
            EngineRules rules) {
        this(data, strategy, planner, sizer, costs, rules, RiskGuard.OFF);
    }

    public BacktestEngine(MarketData data, Strategy strategy, Planner planner, Sizer sizer, CostModel costs,
            EngineRules rules, RiskGuard guard) {
        this.guard = guard;
        this.data = data;
        this.strategy = strategy;
        this.planner = planner;
        this.sizer = sizer;
        this.costs = costs;
        this.rules = rules;
    }

    public BacktestResult run(BacktestSettings settings) {
        return run(settings, false);
    }

    /**
     * @param decideOnLastDay also run the strategy at the close of the last day, and return those buys as the
     *     orders for the next session (the daily picks); a normal backtest leaves them out because they could
     *     never be filled inside the period
     */
    public BacktestResult run(BacktestSettings settings, boolean decideOnLastDay) {
        TradingCalendar cal = data.calendar();
        int start = cal.ceilingIndex(settings.from());
        int end = cal.floorIndex(settings.to());
        if (start > end || start >= cal.size()) {
            throw new IllegalArgumentException("no trading days between " + settings.from() + " and " + settings.to());
        }
        Run run = new Run(settings.capital());
        for (int c = start; c <= end; c++) {
            run.day(c, c < end || decideOnLastDay);
        }
        List<BacktestResult.Order> next = !decideOnLastDay ? List.of() : run.pending.stream()
                .map(b -> new BacktestResult.Order(b.plan(), b.quantity(), b.lossAtStop())).toList();
        List<BacktestResult.Holding> holdings = run.open.stream().map(p -> new BacktestResult.Holding(p.symbol,
                cal.day(p.entryDay), p.quantity, p.entryPrice, p.stop, p.target, p.daysHeld, p.plan.maxHoldingDays(),
                p.exitAtNextOpen)).toList();
        run.finish(end);
        return new BacktestResult(List.copyOf(run.trades), List.copyOf(run.equity), Map.copyOf(run.noTrade),
                run.signals, next, holdings);
    }

    /** The state of one run. */
    private final class Run {
        Money cash;
        final List<Position> open = new ArrayList<>();
        List<PendingBuy> pending = new ArrayList<>();
        final List<Trade> trades = new ArrayList<>();
        final List<EquityPoint> equity = new ArrayList<>();
        final Map<String, Integer> noTrade = new TreeMap<>();
        int signals;
        Set<String> soldToday = new HashSet<>();
        final RiskGuard.Run brakes = guard.start();

        Run(Money capital) {
            this.cash = capital;
        }

        void day(int c, boolean decide) {
            soldToday = new HashSet<>();
            beforeOpen(c);
            atOpen(c);
            duringDay(c);
            atClose(c, decide);
        }

        void beforeOpen(int c) {
            for (MarketData.Rename r : data.renamesOn(c)) {
                for (Position p : open) {
                    if (p.symbol.equals(r.from())) {
                        p.symbol = r.to();
                    }
                }
                pending.removeIf(b -> b.plan().symbol().equals(r.from()) && reject("renamed on the entry day"));
            }
            for (MarketData.Split s : data.splitsOn(c)) {
                for (Position p : open) {
                    if (p.symbol.equals(s.symbol())) {
                        p.applySplit(s.factor());
                    }
                }
                pending.removeIf(b -> b.plan().symbol().equals(s.symbol()) && reject("split or bonus on the entry day"));
            }
            for (MarketData.Dividend d : data.dividendsOn(c)) {
                for (Position p : open) {
                    if (p.symbol.equals(d.symbol())) {
                        Money amount = Money.of(d.perShare().multiply(BigDecimal.valueOf(p.quantity)));
                        p.dividends = p.dividends.plus(amount);
                        cash = cash.plus(amount);
                    }
                }
            }
        }

        void atOpen(int c) {
            for (Iterator<Position> it = open.iterator(); it.hasNext();) {
                Position p = it.next();
                if (p.exitAtNextOpen == null) {
                    continue;
                }
                SymbolSeries s = data.series(p.symbol);
                int b = s == null ? -1 : s.barOn(c);
                if (b < 0 || locked(s, b)) {
                    continue;  // try again at the next open
                }
                sell(p, c, paise(s.openPaise(b)), p.exitAtNextOpen);
                it.remove();
            }
            for (PendingBuy pb : pending) {
                buy(pb, c);
            }
            pending = new ArrayList<>();
        }

        void buy(PendingBuy pb, int c) {
            TradePlan plan = pb.plan();
            SymbolSeries s = data.series(plan.symbol());
            int b = s == null ? -1 : s.barOn(c);
            if (b < 0) {
                reject("did not trade on the entry day");
                return;
            }
            if (locked(s, b)) {
                reject("no fill: locked at a circuit limit");
                return;
            }
            Money openPrice = paise(s.openPaise(b));
            if (openPrice.compareTo(plan.entryHigh()) > 0) {
                reject("opened above the entry range (gap not chased)");
                return;
            }
            if (openPrice.compareTo(plan.stop()) <= 0) {
                reject("opened at or below the stop");
                return;
            }
            Money fill = costs.fillPrice(Side.BUY, openPrice);
            long byLiquidity = Money.of(BigDecimal.valueOf(s.tradedValue(b)).multiply(rules.maxFillPctOfDayValue())
                    .divide(HUNDRED)).amount().divide(fill.amount(), 0, RoundingMode.FLOOR).longValue();
            long qty = Math.min(pb.quantity(), byLiquidity);
            qty = largest(q -> buyCost(q, fill).compareTo(cash) <= 0, qty);
            if (qty <= 0) {
                reject(byLiquidity <= 0 ? "no fill: entry-day liquidity cap" : "no fill: not enough cash");
                return;
            }
            Charges charges = costs.deliveryBuy(fill.times(qty));
            cash = cash.minus(fill.times(qty)).minus(charges.total());
            Money loss = qty == pb.quantity() ? pb.lossAtStop()
                    : pb.lossAtStop().times(BigDecimal.valueOf(qty).divide(BigDecimal.valueOf(pb.quantity()), 10,
                            RoundingMode.HALF_UP));
            open.add(new Position(plan, c, qty, openPrice, fill, charges.total(), loss));
        }

        void duringDay(int c) {
            for (Iterator<Position> it = open.iterator(); it.hasNext();) {
                Position p = it.next();
                SymbolSeries s = data.series(p.symbol);
                int b = s == null ? -1 : s.barOn(c);
                if (b < 0 || locked(s, b)) {
                    continue;
                }
                Money o = paise(s.openPaise(b));
                Money h = paise(s.highPaise(b));
                Money l = paise(s.lowPaise(b));
                if (o.compareTo(p.stop) <= 0) {
                    sell(p, c, o, ExitReason.STOP_GAP);
                } else if (l.compareTo(p.stop) <= 0) {
                    sell(p, c, p.stop, ExitReason.STOP);
                } else if (o.compareTo(p.target) >= 0) {
                    sell(p, c, o, ExitReason.TARGET_GAP);
                } else if (h.compareTo(p.target) >= 0) {
                    sell(p, c, p.target, ExitReason.TARGET);
                } else {
                    continue;
                }
                it.remove();
            }
        }

        void atClose(int c, boolean decide) {
            Money holdings = Money.ZERO;
            for (Iterator<Position> it = open.iterator(); it.hasNext();) {
                Position p = it.next();
                SymbolSeries s = data.series(p.symbol);
                int last = s == null ? -1 : s.lastBarUpTo(c);
                p.daysWithoutTrading = s != null && s.barOn(c) >= 0 ? 0 : p.daysWithoutTrading + 1;
                if (p.daysWithoutTrading >= rules.noTradingWriteOffDays()) {
                    close(p, c, Money.ZERO, Money.ZERO, Money.ZERO, ExitReason.NO_TRADING);
                    it.remove();
                    continue;
                }
                if (last >= 0) {
                    holdings = holdings.plus(paise(s.closePaise(last)).times(p.quantity));
                }
            }
            Money equityNow = cash.plus(holdings);
            equity.add(new EquityPoint(data.calendar().day(c), cash, holdings, equityNow, open.size()));
            for (Position p : open) {
                p.daysHeld++;
                if (p.exitAtNextOpen != null) {
                    continue;
                }
                if (p.daysHeld >= p.plan.maxHoldingDays()) {
                    p.exitAtNextOpen = ExitReason.TIME_LIMIT;
                } else if (eventAhead(p.symbol, c, p.plan.maxHoldingDays() - p.daysHeld)) {
                    p.exitAtNextOpen = ExitReason.CORPORATE_EVENT;
                }
            }
            RiskGuard.Decision allowed = brakes.atClose(c, equityNow, guard.enabled()
                    ? new RiskGuard.Market(Trend.of(data.viewAt(c).niftyCloses()), data.breadthPct(c))
                    : new RiskGuard.Market(Trend.UNKNOWN, Double.NaN));
            if (decide) {
                decide(c, equityNow, allowed);
            }
        }

        /** An event known by today whose ex-date we can still sell before, within the remaining holding days. */
        boolean eventAhead(String symbol, int c, int remainingDays) {
            for (MarketData.ExitEvent e : data.exitEvents(symbol)) {
                if (e.knownDay() <= c && e.exDay() >= c + 2 && e.exDay() <= c + remainingDays + 1) {
                    return true;
                }
            }
            return false;
        }

        void decide(int c, Money equityNow, RiskGuard.Decision allowed) {
            MarketView view = data.viewAt(c);
            List<Signal> proposed = strategy.signals(view);
            signals += proposed.size();
            if (allowed.blocked()) {
                proposed.forEach(sig -> reject(allowed.blockedBy()));
                return;
            }
            Map<String, double[]> returns = new HashMap<>();
            Money freeCash = cash;
            Money openRisk = Money.ZERO;
            Set<String> taken = new HashSet<>();
            Set<String> holding = new HashSet<>();
            for (Position p : open) {
                openRisk = openRisk.plus(p.lossAtStop);
                taken.add(p.symbol);
                if (p.exitAtNextOpen == null) {
                    holding.add(p.symbol);   // a position sold at the next open no longer counts for correlation
                }
            }
            int positions = open.size();
            for (Signal sig : proposed) {
                if (!taken.add(sig.symbol())) {
                    reject("already held or already chosen");
                    continue;
                }
                if (!view.universe().contains(sig.symbol())) {
                    reject("not in this month's universe");
                    continue;
                }
                History h = view.history(sig.symbol()).orElse(null);
                if (h == null) {
                    reject("no price history");
                    continue;
                }
                PlanResult pr = planner.plan(h, sig.horizon(), sig.rule(), sig.holdingDays());
                if (!pr.hasPlan()) {
                    reject(pr.noTradeReason());
                    continue;
                }
                TradePlan plan = pr.plan();
                if (view.exitEventWithin(sig.symbol(), plan.maxHoldingDays() + 1)) {
                    reject("demerger, scheme or delisting announced within the holding period");
                    continue;
                }
                BigDecimal factor = allowed.sizeFactor();
                // At most half size: a drawdown brake and a correlated holding do not compound to a quarter
                if (guard.enabled() && correlatedWithHeld(view, sig.symbol(), holding, returns)) {
                    factor = factor.min(new BigDecimal("0.5"));
                }
                Sizing size = sizer.size(new SizingRequest(plan, equityNow, freeCash, openRisk, positions,
                        h.averageTradedValue(20), factor));
                if (size.quantity() <= 0) {
                    reject(size.limitingRule());
                    continue;
                }
                pending.add(new PendingBuy(plan, size.quantity(), size.lossAtStop()));
                holding.add(sig.symbol());
                Money fill = costs.fillPrice(Side.BUY, plan.entryHigh());
                freeCash = freeCash.minus(buyCost(size.quantity(), fill));
                openRisk = openRisk.plus(size.lossAtStop());
                positions++;
            }
        }

        /**
         * True if the candidate's daily returns over the correlation window moved with any stock already held or
         * chosen today above the correlation limit (the roadmap counts such a pair as one position).
         */
        boolean correlatedWithHeld(MarketView view, String symbol, Set<String> others, Map<String, double[]> cache) {
            double[] mine = cache.computeIfAbsent(symbol, s -> dailyReturns(view, s));
            for (String o : others) {
                if (o.equals(symbol)) {
                    continue;
                }
                double r = RiskGuard.correlation(mine, cache.computeIfAbsent(o, s -> dailyReturns(view, s)));
                if (!Double.isNaN(r) && r > guard.correlationLimit()) {
                    return true;
                }
            }
            return false;
        }

        double[] dailyReturns(MarketView view, String symbol) {
            int n = guard.correlationDays();
            int today = view.dayIndex();
            double[] r = new double[n];
            for (int k = 0; k < n; k++) {
                int d = today - n + 1 + k;
                double a = d - 1 < 0 ? Double.NaN : view.closeOn(symbol, d - 1);
                double b = d < 0 ? Double.NaN : view.closeOn(symbol, d);
                r[k] = a > 0 && b > 0 ? b / a - 1 : Double.NaN;
            }
            return r;
        }

        void sell(Position p, int c, Money price, ExitReason reason) {
            Money fill = costs.fillPrice(Side.SELL, price);
            Money value = fill.times(p.quantity);
            Charges charges = costs.deliverySell(value, soldToday.add(p.symbol));
            close(p, c, price, fill, charges.total(), reason);
        }

        void close(Position p, int c, Money reference, Money fill, Money sellCharges, ExitReason reason) {
            Money proceeds = fill.times(p.quantity).minus(sellCharges);
            cash = cash.plus(proceeds);
            brakes.tradeClosed(proceeds.minus(p.cost()).plus(p.dividends));
            trades.add(new Trade(p.plan, data.calendar().day(p.entryDay), p.entryQuantity, p.entryPrice,
                    p.buyCharges, data.calendar().day(c), p.quantity, fill, sellCharges, p.dividends, reason,
                    c - p.entryDay + 1, proceeds.minus(p.cost()).plus(p.dividends), p.entryReference, reference));
        }

        void finish(int end) {
            for (Position p : open) {
                SymbolSeries s = data.series(p.symbol);
                int last = s == null ? -1 : s.lastBarUpTo(end);
                Money price = last < 0 ? Money.ZERO : paise(s.closePaise(last));
                trades.add(new Trade(p.plan, data.calendar().day(p.entryDay), p.entryQuantity, p.entryPrice,
                        p.buyCharges, data.calendar().day(end), p.quantity, price, Money.ZERO, p.dividends,
                        ExitReason.OPEN_AT_END, end - p.entryDay + 1,
                        price.times(p.quantity).minus(p.cost()).plus(p.dividends), p.entryReference, price));
            }
            open.clear();
        }

        Money buyCost(long qty, Money fill) {
            Money value = fill.times(qty);
            return value.plus(costs.deliveryBuy(value).total());
        }

        boolean reject(String reason) {
            noTrade.merge(reason, 1, Integer::sum);
            return true;
        }
    }

    private static boolean locked(SymbolSeries s, int bar) {
        return s.highPaise(bar) == s.lowPaise(bar);
    }

    private static Money paise(int p) {
        return Money.of(BigDecimal.valueOf(p, 2));
    }

    private static long largest(LongPredicate ok, long max) {
        long lo = 0;
        long hi = max;
        while (lo < hi) {
            long mid = lo + (hi - lo + 1) / 2;
            if (ok.test(mid)) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }
}
