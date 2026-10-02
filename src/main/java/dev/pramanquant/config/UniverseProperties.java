package dev.pramanquant.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Rules for the monthly tradable universe: the most liquid company shares, point in time. */
@Validated
@ConfigurationProperties("praman.universe")
public record UniverseProperties(
        @Positive int version,
        @Positive int size,
        @Min(5) int lookbackDays,
        @Positive int minDaysTraded,
        @NotNull @DecimalMin("0") BigDecimal minLastClose,
        @NotBlank String isinPrefix) {

    public UniverseProperties {
        if (minDaysTraded > lookbackDays) {
            throw new IllegalArgumentException("min-days-traded cannot be more than lookback-days");
        }
    }
}
