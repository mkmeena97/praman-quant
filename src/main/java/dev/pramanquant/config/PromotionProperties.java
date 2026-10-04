package dev.pramanquant.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** The minimums a strategy must reach out-of-sample before paper trading. */
@Validated
@ConfigurationProperties("praman.promotion")
public record PromotionProperties(
        @Positive int version,
        @Positive int minTrades,
        @NotNull @DecimalMin("1") BigDecimal minProfitFactor,
        @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal minShareOfPositiveYears,
        @NotNull @DecimalMin("1") @DecimalMax("100") BigDecimal maxMonteCarloDrawdownPct,
        @NotNull @DecimalMin("0") BigDecimal minSharpe,
        @NotNull @DecimalMin("0.5") @DecimalMax("1") BigDecimal minDeflatedSharpe,
        @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal minOosToIsProfitFactor,
        @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal maxStabilitySharpeDrop) {}
