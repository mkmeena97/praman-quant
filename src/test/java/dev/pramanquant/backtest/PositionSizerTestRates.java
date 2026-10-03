package dev.pramanquant.backtest;

import dev.pramanquant.config.CostProperties;
import dev.pramanquant.costs.CostModel;
import java.math.BigDecimal;

/** Upstox delivery rates as in config/costs.yaml version 2, for engine tests. */
final class PositionSizerTestRates {

    static final CostModel UPSTOX = new CostModel("Upstox", new CostProperties.Delivery(new BigDecimal("20"),
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("0.00307"), new BigDecimal("0.0001"),
            new BigDecimal("0.015"), new BigDecimal("18"), new BigDecimal("20"), new BigDecimal("0.1")));

    private PositionSizerTestRates() {}
}
