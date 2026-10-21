package dev.pramanquant.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The portfolio brakes that sit on top of the per-trade limits (risk.yaml, section praman.guard). The drawdown,
 * daily-loss, kill-switch and correlation thresholds themselves are in {@link RiskProperties}; this adds what
 * happens after a brake trips, and the market filters.
 *
 * @param brakePauseDays after the second drawdown brake trips, no new trades for this many trading days; then the
 *     peak is reset to the equity at that time (the roadmap's "review required", done by waiting in a backtest)
 * @param killSwitchPauseDays the same after the kill switch trips
 * @param breadthMinPct no new long entries when fewer than this percentage of universe stocks close above their
 *     200-day average
 * @param trendFilter no new long entries when the Nifty is in a falling trend (below its 200-day average, with the
 *     50-day average below the 200-day)
 */
@Validated
@ConfigurationProperties("praman.guard")
public record GuardProperties(
        @Positive int brakePauseDays,
        @Positive int killSwitchPauseDays,
        @DecimalMin("0") @DecimalMax("100") BigDecimal breadthMinPct,
        boolean trendFilter) {}
