package dev.pramanquant.costs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.costs.CostModel.Charges;
import dev.pramanquant.costs.CostModel.Side;
import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Every number here is worked out by hand from Upstox's published rates (config/costs.yaml version 2). */
class CostModelTest {

    static final CostProperties.Delivery UPSTOX = new CostProperties.Delivery(new BigDecimal("20"),
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("20"), new BigDecimal("0.1"));

    final CostModel model = new CostModel("Upstox", UPSTOX);

    @Test
    void buyingTenThousandRupeesOfStock() {
        // 50 shares at Rs 200 = Rs 10,000
        Charges c = model.deliveryBuy(Money.of("200").times(50));
        assertThat(c.brokerage()).isEqualTo(Money.of("20.00"));
        assertThat(c.stt()).isEqualTo(Money.of("10.00"));      // 0.1%
        assertThat(c.exchange()).isEqualTo(Money.of("0.31"));  // 0.00307% = 0.307
        assertThat(c.sebi()).isEqualTo(Money.of("0.01"));      // Rs 10 per crore
        assertThat(c.stampDuty()).isEqualTo(Money.of("1.50")); // 0.015%
        assertThat(c.dp()).isEqualTo(Money.ZERO);
        assertThat(c.gst()).isEqualTo(Money.of("3.66"));       // 18% of 20.32 = 3.6576
        assertThat(c.total()).isEqualTo(Money.of("35.48"));
    }

    @Test
    void sellingItLaterAtRs220() {
        // 50 shares at Rs 220 = Rs 11,000, the first sell of this stock today
        Charges c = model.deliverySell(Money.of("220").times(50), true);
        assertThat(c.brokerage()).isEqualTo(Money.of("20.00"));
        assertThat(c.stt()).isEqualTo(Money.of("11.00"));
        assertThat(c.exchange()).isEqualTo(Money.of("0.34"));  // 0.3377
        assertThat(c.sebi()).isEqualTo(Money.of("0.01"));      // 0.011
        assertThat(c.stampDuty()).isEqualTo(Money.ZERO);       // stamp duty is on the buy side only
        assertThat(c.dp()).isEqualTo(Money.of("20.00"));
        assertThat(c.gst()).isEqualTo(Money.of("7.26"));       // 18% of 40.35 = 7.263
        assertThat(c.total()).isEqualTo(Money.of("58.61"));
    }

    @Test
    void aSecondSellOfTheSameStockOnTheSameDayPaysNoDpCharge() {
        Charges c = model.deliverySell(Money.of("11000"), false);
        assertThat(c.dp()).isEqualTo(Money.ZERO);
        assertThat(c.gst()).isEqualTo(Money.of("3.66"));       // 18% of 20.35 = 3.663
        assertThat(c.total()).isEqualTo(Money.of("35.01"));
    }

    @Test
    void sttIsRoundedToTheNearestRupee() {
        assertThat(model.deliveryBuy(Money.of("10004")).stt()).isEqualTo(Money.of("10"));   // 10.004
        assertThat(model.deliveryBuy(Money.of("10500")).stt()).isEqualTo(Money.of("11"));   // 10.5
        assertThat(model.deliveryBuy(Money.of("1449")).stt()).isEqualTo(Money.of("1"));     // 1.449
    }

    @Test
    void slippageAlwaysGoesAgainstUs() {
        assertThat(model.fillPrice(Side.BUY, Money.of("200"))).isEqualTo(Money.of("200.20"));
        assertThat(model.fillPrice(Side.SELL, Money.of("220"))).isEqualTo(Money.of("219.78"));
        // 0.1% of 123.45 is 0.12345: the buy rounds up, the sell rounds down
        assertThat(model.fillPrice(Side.BUY, Money.of("123.45"))).isEqualTo(Money.of("123.58"));
        assertThat(model.fillPrice(Side.SELL, Money.of("123.45"))).isEqualTo(Money.of("123.32"));
    }

    @Test
    void refusesZeroOrNegativeValues() {
        assertThatThrownBy(() -> model.deliveryBuy(Money.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> model.fillPrice(Side.BUY, Money.of("-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static final CostProperties.Delivery ZERODHA = new CostProperties.Delivery(BigDecimal.ZERO,
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("13"), new BigDecimal("0.1"));

    static final CostProperties BOTH = new CostProperties(3, "Upstox", UPSTOX,
            java.util.Map.of("zerodha", new CostProperties.Alternative("Zerodha", ZERODHA)));

    @Test
    void aRunCanAskForAnotherBrokersRates() {
        assertThat(CostModel.select(BOTH, "").broker()).isEqualTo("Upstox");
        assertThat(CostModel.select(BOTH, "upstox").broker()).isEqualTo("Upstox");
        CostModel zerodha = CostModel.select(BOTH, "Zerodha");
        assertThat(zerodha.broker()).isEqualTo("Zerodha");
        // The same Rs 11,000 sale: no brokerage, DP Rs 13 + GST (Zerodha publishes Rs 15.34 with GST)
        Charges c = zerodha.deliverySell(Money.of("220").times(50), true);
        assertThat(c.brokerage()).isEqualTo(Money.ZERO);
        assertThat(c.stt()).isEqualTo(Money.of("11.00"));
        assertThat(c.exchange()).isEqualTo(Money.of("0.34"));
        assertThat(c.dp()).isEqualTo(Money.of("13.00"));
        assertThat(c.gst()).isEqualTo(Money.of("2.40"));        // 18% of 0 + 0.34 + 0.01 + 13 = 2.403
        assertThat(c.total()).isEqualTo(Money.of("26.75"));
    }

    @Test
    void anUnknownBrokerIsRefusedNotSilentlyReplaced() {
        assertThatThrownBy(() -> CostModel.select(BOTH, "zerodah"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Known: upstox, zerodha");
    }
}
