package dev.pramanquant.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Trade plan rules for each horizon. ATR multiples and the reward-to-risk ratio are plain numbers. */
@Validated
@ConfigurationProperties("praman.plans")
public record PlanProperties(@Positive int version, @Positive @Max(100) int atrDays, @NotNull @Valid Rules swing,
        @NotNull @Valid Rules longTerm) {

    public record Rules(
            @NotNull @DecimalMin("0") @DecimalMax("2") BigDecimal entryBandAtr,
            @Positive @Max(250) int swingLowDays,
            @NotNull @DecimalMin("0.1") @DecimalMax("10") BigDecimal stopMinAtr,
            @NotNull @DecimalMin("0.1") @DecimalMax("10") BigDecimal stopMaxAtr,
            @NotNull @DecimalMin("0.5") @DecimalMax("10") BigDecimal rewardRisk,
            @Positive @Max(500) int maxHoldingDays) {

        public Rules {
            if (stopMinAtr != null && stopMaxAtr != null && stopMinAtr.compareTo(stopMaxAtr) > 0) {
                throw new IllegalArgumentException("stop-min-atr must not exceed stop-max-atr");
            }
        }
    }
}
