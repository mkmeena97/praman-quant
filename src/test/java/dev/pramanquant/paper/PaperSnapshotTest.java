package dev.pramanquant.paper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.backtest.EquityPoint;
import dev.pramanquant.backtest.ExitReason;
import dev.pramanquant.backtest.Trade;
import dev.pramanquant.config.CostProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class PaperSnapshotTest {

    static final LocalDate START = LocalDate.of(2026, 10, 1);
    static final LocalDate MON = LocalDate.of(2026, 10, 5);

    /** Upstox rates without slippage, so the card's rupees can be checked against CostModelTest's hand sums. */
    static final CostModel NO_SLIP = new CostModel("Upstox", new CostProperties.Delivery(new BigDecimal("20"),
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("20"), BigDecimal.ZERO));

    static final PaperAccount ACCOUNT = new PaperAccount("main", "results", "results(hold=60, surprise=5)",
            "hold=60.0;surprise=5.0", Money.of("50000"), "Upstox", START, "abc");

    static PaperSnapshot.Context context(boolean recorded, Set<String> issued) {
        TreeMap<LocalDate, BigDecimal> nifty = new TreeMap<>(Map.of(START, new BigDecimal("25000"),
                MON, new BigDecimal("25500")));
        return new PaperSnapshot.Context(ACCOUNT, "buy after results", MON,
                OffsetDateTime.of(2026, 10, 5, 19, 30, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)), recorded, issued,
                new PaperReport.Check(1, 0, List.of(), List.of()), s -> Money.of("210"), nifty,
                s -> "Results beat the average by 7.2%", NO_SLIP);
    }

    static BacktestResult result() {
        TradePlan plan = new TradePlan("AAA", Horizon.SWING, "results", MON, Money.of("199"), Money.of("197"),
                Money.of("200"), Money.of("190"), Money.of("220"), 60, BigDecimal.ONE);
        TradePlan old = new TradePlan("OLD", Horizon.SWING, "results", START, Money.of("100"), Money.of("99"),
                Money.of("101"), Money.of("90"), Money.of("120"), 60, BigDecimal.ONE);
        Trade closed = new Trade(old, START.plusDays(1), 10, Money.of("100"), Money.of("5"), MON, 10,
                Money.of("120"), Money.of("6"), Money.ZERO, ExitReason.TARGET, 2, Money.of("189"), Money.of("100"),
                Money.of("120"));
        List<EquityPoint> eq = List.of(
                new EquityPoint(START, Money.of("50000"), Money.ZERO, Money.of("50000"), 0),
                new EquityPoint(MON, Money.of("40189"), Money.of("10500"), Money.of("50689"), 1));
        var holding = new BacktestResult.Holding("BBB", START.plusDays(1), 50, Money.of("200"), Money.of("190"),
                Money.of("220"), 2, 60, null);
        return new BacktestResult(List.of(closed), eq, Map.of("open risk limit", 3, "no signal", 9), 4,
                List.of(new BacktestResult.Order(plan, 50, Money.of("540.00"))), List.of(holding));
    }

    @Test
    void aPickBecomesACardWithItsRupeesAfterCharges() {
        String json = PaperSnapshot.build(context(true, Set.of("AAA")), result());
        // 50 shares bought at 200 (Rs 10,000, charges 35.48) and sold at 220 (Rs 11,000, charges 58.61)
        assertThat(json).contains("\"symbol\":\"AAA\",\"rule\":\"results\",\"why\":\"Results beat the average by 7.2%\","
                + "\"recorded\":true,\"buyOn\":\"2026-10-06\",\"quantity\":50,\"entryLow\":197.00,\"entryHigh\":200.00,"
                + "\"invest\":10000.00,\"investPctAccount\":19.73,\"stop\":190.00,\"target\":220.00,\"holdDays\":60");
        assertThat(json).contains("\"lossAtStop\":540.00,\"lossPctAccount\":1.07,\"profitAtTarget\":905.91,"
                + "\"profitPctPosition\":9.03");
    }

    @Test
    void picksFromALateRunAreShownButNotRecorded() {
        String json = PaperSnapshot.build(context(false, Set.of()), result());
        assertThat(json).contains("\"recorded\":false,\"picks\"");
        assertThat(json).contains("\"symbol\":\"AAA\",\"rule\":\"results\",\"why\":\"Results beat the average by 7.2%\","
                + "\"recorded\":false");
    }

    @Test
    void positionsTradesTheNiftyAndTheEvidenceAreIncluded() {
        String json = PaperSnapshot.build(context(true, Set.of("AAA")), result());
        assertThat(json).contains("\"holdings\":[{\"symbol\":\"BBB\",\"entryDate\":\"2026-10-02\",\"quantity\":50,"
                + "\"entryPrice\":200.00,\"lastClose\":210.00,\"value\":10500.00,\"changePct\":5.0");
        assertThat(json).contains("\"closed\":[{\"symbol\":\"OLD\"");
        assertThat(json).contains("\"exitReason\":\"target\",\"daysHeld\":2,\"charges\":11.00,\"netPnl\":189.00");
        // The Nifty rose 2%, rebased to the account's Rs 50,000
        assertThat(json).contains("{\"date\":\"2026-10-05\",\"equity\":50689.00,\"cash\":40189.00,\"positions\":1,"
                + "\"nifty\":51000.0}");
        assertThat(json).contains("\"returnPct\":1.38,\"niftyReturnPct\":2.0,\"closedTrades\":1,\"won\":1,"
                + "\"closedPnl\":189.00,\"openPositions\":1");
        assertThat(json).contains("\"turnedDown\":[{\"reason\":\"no signal\",\"count\":9},"
                + "{\"reason\":\"open risk limit\",\"count\":3}]");
        assertThat(json).contains("\"evidence\":{\"matching\":1,\"notFilled\":0,\"notInTime\":[],\"changed\":[],"
                + "\"clean\":true}");
    }
}
