package dev.pramanquant.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Indian equity charges as one broker publishes them. Percent values are percentages of traded value.
 * {@code alternatives} holds other brokers' rates (key: a short name such as "zerodha"), used only when a run asks.
 */
@Validated
@ConfigurationProperties("praman.costs")
public record CostProperties(@Positive int version, @NotBlank String broker, @NotNull @Valid Delivery delivery,
        Map<String, @Valid Alternative> alternatives) {

    public CostProperties {
        alternatives = alternatives == null ? Map.of() : Map.copyOf(alternatives);
    }

    public record Alternative(@NotBlank String broker, @NotNull @Valid Delivery delivery) {}

    public record Delivery(
            @NotNull @DecimalMin("0") BigDecimal brokeragePerOrder,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal sttBuyPct,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal sttSellPct,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal exchangePct,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal sebiPct,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal stampDutyBuyPct,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal gstPct,
            @NotNull @DecimalMin("0") BigDecimal dpChargePerSell,
            @NotNull @DecimalMin("0") @DecimalMax("5") BigDecimal slippagePerSidePct) {}
}
