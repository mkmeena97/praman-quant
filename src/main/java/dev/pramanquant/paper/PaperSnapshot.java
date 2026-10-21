package dev.pramanquant.paper;

import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.backtest.EquityPoint;
import dev.pramanquant.backtest.ExitReason;
import dev.pramanquant.backtest.Trade;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.json.Json;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.function.Function;

/**
 * The dashboard's view of one paper account after a run, as one JSON document: the next session's picks as
 * recommendation cards, open positions, closed trades, the account against the Nifty, and the evidence check.
 * Pure: every number comes from the run's result and the cost model; nothing is decided here.
 */
final class PaperSnapshot {

    private PaperSnapshot() {}

    /** What the run knows beyond the engine's result. */
    record Context(PaperAccount account, String description, LocalDate lastDay, OffsetDateTime runAt,
            boolean recordedToday, Set<String> issuedToday, PaperReport.Check check,
            Function<String, Money> lastClose, NavigableMap<LocalDate, BigDecimal> nifty,
            Function<String, String> why, CostModel costs) {}

    static String build(Context c, BacktestResult r) {
        PaperAccount a = c.account();
        LocalDate next = PaperReport.addWeekdays(c.lastDay(), 1);
        BigDecimal capital = a.capital().amount();

        // Percentages on a card are of the account's value now, the same base the sizer used
        BigDecimal accountNow = r.equity().get(r.equity().size() - 1).equity().amount();
        Json.Arr picks = Json.arr();
        for (BacktestResult.Order o : r.nextSession()) {
            picks.add(card(c, o, next, accountNow));
        }

        Json.Arr holdings = Json.arr();
        for (BacktestResult.Holding h : r.holdings()) {
            Money close = c.lastClose().apply(h.symbol());
            Money value = close == null ? null : close.times(h.quantity());
            holdings.add(Json.obj().put("symbol", h.symbol()).put("entryDate", h.entryDate())
                    .put("quantity", h.quantity()).put("entryPrice", h.entryPrice()).put("lastClose", close)
                    .put("value", value)
                    .put("changePct", close == null ? null : pct(close.amount(), h.entryPrice().amount()))
                    .put("stop", h.stop()).put("target", h.target()).put("daysHeld", h.daysHeld())
                    .put("maxHoldingDays", h.maxHoldingDays())
                    .put("sellAtNextOpen", h.sellAtNextOpen() == null ? null
                            : h.sellAtNextOpen() == ExitReason.TIME_LIMIT ? "time limit reached"
                                    : "corporate event ahead"));
        }

        List<Trade> closed = r.trades().stream().filter(t -> t.exitReason() != ExitReason.OPEN_AT_END)
                .sorted(Comparator.comparing(Trade::exitDate).reversed().thenComparing(Trade::symbol)).toList();
        Json.Arr closedJson = Json.arr();
        Money total = Money.ZERO;
        int won = 0;
        for (Trade t : closed) {
            total = total.plus(t.netPnl());
            won += t.netPnl().amount().signum() > 0 ? 1 : 0;
            closedJson.add(Json.obj().put("symbol", t.symbol()).put("signalDate", t.plan().signalDate())
                    .put("entryDate", t.entryDate()).put("quantity", t.entryQuantity())
                    .put("entryPrice", t.entryPrice()).put("exitDate", t.exitDate()).put("exitPrice", t.exitPrice())
                    .put("exitReason", t.exitReason().name().toLowerCase().replace('_', ' '))
                    .put("daysHeld", t.daysHeld()).put("charges", t.buyCharges().plus(t.sellCharges()))
                    .put("netPnl", t.netPnl()));
        }

        Json.Arr equity = Json.arr();
        BigDecimal niftyStart = niftyAt(c.nifty(), a.startDate());
        for (EquityPoint p : r.equity()) {
            BigDecimal n = niftyAt(c.nifty(), p.date());
            // The Nifty rebased to the account's capital on its first day, so both lines start together
            Double niftyRebased = niftyStart == null || n == null ? null
                    : capital.doubleValue() * n.doubleValue() / niftyStart.doubleValue();
            equity.add(Json.obj().put("date", p.date()).put("equity", p.equity()).put("cash", p.cash())
                    .put("positions", p.positions()).put("nifty", niftyRebased == null ? null : round2(niftyRebased)));
        }
        EquityPoint last = r.equity().get(r.equity().size() - 1);
        BigDecimal niftyEnd = niftyAt(c.nifty(), c.lastDay());

        Json.Arr reasons = Json.arr();
        r.noTradeReasons().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).forEach(e -> reasons.add(Json.obj()
                .put("reason", e.getKey()).put("count", e.getValue())));

        PaperReport.Check k = c.check();
        return Json.obj()
                .put("account", Json.obj().put("name", a.name()).put("variant", a.variant())
                        .put("rule", c.description()).put("capital", a.capital()).put("broker", a.broker())
                        .put("startDate", a.startDate()).put("riskRules", a.riskRules()))
                .put("lastDay", c.lastDay()).put("nextSession", next).put("runAt", c.runAt())
                .put("recorded", c.recordedToday())
                .put("picks", picks).put("turnedDown", reasons)
                .put("holdings", holdings).put("closed", closedJson)
                .put("summary", Json.obj().put("equity", last.equity()).put("cash", last.cash())
                        .put("returnPct", round2(pct(last.equity().amount(), capital)))
                        .put("niftyReturnPct", niftyStart == null || niftyEnd == null ? null
                                : round2(pct(niftyEnd, niftyStart)))
                        .put("closedTrades", closed.size()).put("won", won).put("closedPnl", total)
                        .put("openPositions", r.holdings().size()))
                .put("equity", equity)
                .put("evidence", Json.obj().put("matching", k.evidence()).put("notFilled", k.notFilled())
                        .put("notInTime", k.notInTime()).put("changed", k.changed()).put("clean", k.clean()))
                .toString();
    }

    /** One pick as the roadmap's recommendation card: what to do, why, what it can make and what it can lose. */
    private static Json.Obj card(Context c, BacktestResult.Order o, LocalDate next, BigDecimal accountNow) {
        TradePlan p = o.plan();
        long q = o.quantity();
        // Worst allowed entry: the top of the range, with slippage; the target and stop are sold with slippage too
        Money buyFill = c.costs().fillPrice(CostModel.Side.BUY, p.entryHigh());
        Money sellFill = c.costs().fillPrice(CostModel.Side.SELL, p.target());
        Money bought = buyFill.times(q);
        Money buyCharges = c.costs().deliveryBuy(bought).total();
        Money sold = sellFill.times(q);
        Money profit = sold.minus(c.costs().deliverySell(sold, true).total()).minus(bought).minus(buyCharges);
        return Json.obj().put("symbol", p.symbol()).put("rule", p.rule()).put("why", c.why().apply(p.symbol()))
                .put("recorded", c.recordedToday() && c.issuedToday().contains(p.symbol()))
                .put("buyOn", next).put("quantity", q).put("entryLow", p.entryLow()).put("entryHigh", p.entryHigh())
                .put("invest", p.entryHigh().times(q))
                .put("investPctAccount", round2(100 * p.entryHigh().times(q).amount().doubleValue()
                        / accountNow.doubleValue()))
                .put("stop", p.stop()).put("target", p.target())
                .put("holdDays", p.maxHoldingDays()).put("sellByAbout", PaperReport.addWeekdays(next, p.maxHoldingDays()))
                .put("lossAtStop", o.lossAtStop())
                .put("lossPctAccount", round2(100 * o.lossAtStop().amount().doubleValue() / accountNow.doubleValue()))
                .put("profitAtTarget", profit)
                .put("profitPctPosition", round2(100 * profit.amount().doubleValue()
                        / bought.plus(buyCharges).amount().doubleValue()));
    }

    private static BigDecimal niftyAt(NavigableMap<LocalDate, BigDecimal> nifty, LocalDate d) {
        var e = nifty.floorEntry(d);
        return e == null ? null : e.getValue();
    }

    private static double pct(BigDecimal now, BigDecimal from) {
        return from.signum() == 0 ? Double.NaN : 100 * (now.doubleValue() / from.doubleValue() - 1);
    }

    private static double round2(double x) {
        return Double.isNaN(x) ? x : Math.round(x * 100) / 100.0;
    }
}
