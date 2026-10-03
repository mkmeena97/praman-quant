package dev.pramanquant.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;

class RiskPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(Enable.class);

    @EnableConfigurationProperties(RiskProperties.class)
    static class Enable {}

    private ApplicationContextRunner withLimits(String halve, String stop, String kill) {
        return runner.withPropertyValues(
                "praman.risk.version=1", "praman.risk.profile=moderate",
                "praman.risk.max-loss-per-trade-pct=0.75", "praman.risk.max-capital-per-stock-pct=25",
                "praman.risk.max-order-pct-of-daily-traded-value=1", "praman.risk.gap-atr-multiple=2",
                "praman.risk.max-gap-loss-pct=1.5", "praman.risk.max-open-risk-pct=3",
                "praman.risk.max-open-positions=4", "praman.risk.max-sector-pct=40",
                "praman.risk.correlation-window-days=60", "praman.risk.correlation-limit=0.7",
                "praman.risk.daily-loss-brake-pct=2", "praman.risk.drawdown-halve-pct=" + halve,
                "praman.risk.drawdown-stop-pct=" + stop, "praman.risk.kill-switch-drawdown-pct=" + kill,
                "praman.risk.kill-switch-consecutive-losses=6", "praman.risk.max-charges-to-loss-pct=25");
    }

    @Test
    void validLimitsBind() {
        withLimits("5", "8", "10").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(RiskProperties.class).maxLossPerTradePct())
                    .isEqualByComparingTo(new BigDecimal("0.75"));
        });
    }

    @Test
    void misorderedBrakesAreRefused() {
        withLimits("9", "8", "10").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void perTradeRiskAboveOnePercentAndAHalfIsRefused() {
        withLimits("5", "8", "10").withPropertyValues("praman.risk.max-loss-per-trade-pct=5")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
