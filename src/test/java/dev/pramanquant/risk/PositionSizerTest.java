package dev.pramanquant.risk;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.config.RiskProperties;
import dev.pramanquant.costs.CostModel;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Expected quantities worked out by hand from the Upstox rates and the moderate risk profile. */
class PositionSizerTest {

    static final CostModel UPSTOX = new CostModel("Upstox", new CostProperties.Delivery(new BigDecimal("20"),
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("20"), new BigDecimal("0.1")));

    static final RiskProperties MODERATE = new RiskProperties(1, "moderate", new BigDecimal("0.75"),
            new BigDecimal("25"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("1.5"), new BigDecimal("3"),
            4, new BigDecimal("40"), 60, new BigDecimal("0.7"), new BigDecimal("2"), new BigDecimal("5"),
            new BigDecimal("8"), new BigDecimal("10"), 6, new BigDecimal("25"));

    // Buy fill at the top of the range: 101 + 0.1% = 101.101 -> 101.11. Stop fill: 95 - 0.1% -> 94.90.
    // Gap fill: 95 - 2 x ATR 2 = 91, less 0.1% -> 90.90.
    static final TradePlan PLAN = new TradePlan("ABC", Horizon.SWING, "test", LocalDate.of(2026, 3, 2),
            Money.of("100"), Money.of("99"), Money.of("101"), Money.of("95"), Money.of("110"), 10, new BigDecimal("2"));

    final PositionSizer sizer = new PositionSizer(MODERATE, UPSTOX);

    static SizingRequest request(String equity, String openRisk, int positions, double avgValue) {
        return new SizingRequest(PLAN, Money.of(equity), Money.of(equity), Money.of(openRisk), positions, avgValue);
    }

    @Test
    void fiftyThousandRupeesRisksAtMost375PerTrade() {
        // 0.75% of 50,000 = 375. 47 shares lose 372.73 at the stop with all charges; 48 would lose 379.96.
        Sizing s = sizer.size(request("50000", "0", 0, 1e9));
        assertThat(s.quantity()).isEqualTo(47);
        assertThat(s.lossAtStop()).isEqualTo(Money.of("372.73"));
        assertThat(s.gapLoss()).isEqualTo(Money.of("560.71"));  // within 1.5% = 750
        assertThat(s.limitingRule()).isEqualTo("loss at stop");
    }

    @Test
    void theLiquidityCapCanBeTheSmallestLimit() {
        // 1% of an average traded value of 4,50,000 is 4,500: 44 shares at 101.11
        Sizing s = sizer.size(request("50000", "0", 0, 450_000));
        assertThat(s.quantity()).isEqualTo(44);
        assertThat(s.lossAtStop()).isEqualTo(Money.of("353.03"));
        assertThat(s.limitingRule()).isEqualTo("liquidity cap");
    }

    @Test
    void aPositionTooSmallToPayItsChargesIsRefused() {
        // 47 shares: charges 29.49 + 51.37 = 80.86 against a loss at stop of 372.73, 21.7%: allowed.
        // A liquidity cap of 29 shares: charges 77.44 against 257.53, 30.1%: above 25%, refused.
        Sizing s = sizer.size(request("50000", "0", 0, 300_000));
        assertThat(s.quantity()).isZero();
        assertThat(s.limitingRule())
                .isEqualTo("charges above 25% of the loss at stop (position too small to pay its costs)");
    }

    @Test
    void tenThousandRupeesCannotAffordEvenOneShareOfRisk() {
        // budget 75; one share already loses 77.03 because of the flat brokerage and DP charge
        Sizing s = sizer.size(request("10000", "0", 0, 1e9));
        assertThat(s.quantity()).isZero();
        assertThat(s.limitingRule()).isEqualTo("loss at stop above the per-trade limit even for 1 share");
    }

    @Test
    void portfolioLimitsBlockTheTrade() {
        assertThat(sizer.size(request("50000", "0", 4, 1e9)).limitingRule()).isEqualTo("max open positions (4)");
        // 3% of 50,000 = 1,500; 1,200 already at risk + 372.73 is too much
        assertThat(sizer.size(request("50000", "1200", 1, 1e9)).limitingRule())
                .isEqualTo("open risk limit (3% of equity)");
    }
}
