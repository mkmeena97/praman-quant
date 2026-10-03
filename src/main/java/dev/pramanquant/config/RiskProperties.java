package dev.pramanquant.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Risk engine limits. Percent values are percentages of capital (0.75 means 0.75%). */
@Validated
@ConfigurationProperties("praman.risk")
public record RiskProperties(
        @Positive int version,
        @NotBlank String profile,
        @DecimalMin("0.01") @DecimalMax("2") BigDecimal maxLossPerTradePct,
        @DecimalMin("1") @DecimalMax("100") BigDecimal maxCapitalPerStockPct,
        @DecimalMin("0.01") @DecimalMax("10") BigDecimal maxOrderPctOfDailyTradedValue,
        @DecimalMin("1") @DecimalMax("5") BigDecimal gapAtrMultiple,
        @DecimalMin("0.1") @DecimalMax("5") BigDecimal maxGapLossPct,
        @DecimalMin("0.5") @DecimalMax("10") BigDecimal maxOpenRiskPct,
        @Positive int maxOpenPositions,
        @DecimalMin("1") @DecimalMax("100") BigDecimal maxSectorPct,
        @Positive int correlationWindowDays,
        @DecimalMin("0.1") @DecimalMax("1") BigDecimal correlationLimit,
        @DecimalMin("0.1") @DecimalMax("10") BigDecimal dailyLossBrakePct,
        @DecimalMin("1") @DecimalMax("50") BigDecimal drawdownHalvePct,
        @DecimalMin("1") @DecimalMax("50") BigDecimal drawdownStopPct,
        @DecimalMin("1") @DecimalMax("50") BigDecimal killSwitchDrawdownPct,
        @Positive int killSwitchConsecutiveLosses,
        @DecimalMin("1") @DecimalMax("100") BigDecimal maxChargesToLossPct) {

    public RiskProperties {
        // Brakes must tighten in order: halve, then stop, then kill. A mis-ordered file is refused.
        if (drawdownHalvePct != null && drawdownStopPct != null && killSwitchDrawdownPct != null
                && !(drawdownHalvePct.compareTo(drawdownStopPct) < 0
                        && drawdownStopPct.compareTo(killSwitchDrawdownPct) < 0)) {
            throw new IllegalArgumentException(
                    "drawdown limits must satisfy halve < stop < kill-switch");
        }
    }
}
