package dev.pramanquant.plan;

import java.util.Objects;

/** A plan, or the reason there is none (NO-TRADE). Exactly one of the two is set. */
public record PlanResult(TradePlan plan, String noTradeReason) {

    public PlanResult {
        if ((plan == null) == (noTradeReason == null)) {
            throw new IllegalArgumentException("exactly one of plan and reason");
        }
    }

    public static PlanResult of(TradePlan plan) {
        return new PlanResult(Objects.requireNonNull(plan), null);
    }

    public static PlanResult noTrade(String reason) {
        return new PlanResult(null, Objects.requireNonNull(reason));
    }

    public boolean hasPlan() {
        return plan != null;
    }
}
