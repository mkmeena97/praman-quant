package dev.pramanquant.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Indian equity charges. Percent values are percentages of traded value. */
@Validated
@ConfigurationProperties("praman.costs")
public record CostProperties(@Positive int version, @NotNull @Valid Delivery delivery) {

    public record Delivery(
            @DecimalMin("0") BigDecimal brokeragePct,
            @DecimalMin("0") BigDecimal sttBuyPct,
            @DecimalMin("0") BigDecimal sttSellPct,
            @DecimalMin("0") BigDecimal exchangePct,
            @DecimalMin("0") BigDecimal sebiPct,
            @DecimalMin("0") BigDecimal stampDutyBuyPct,
            @DecimalMin("0") BigDecimal gstPct,
            @DecimalMin("0") BigDecimal dpChargePerSell,
            @DecimalMin("0") BigDecimal slippagePerSidePct) {}
}
