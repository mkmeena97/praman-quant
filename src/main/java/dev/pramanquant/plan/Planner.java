package dev.pramanquant.plan;

import dev.pramanquant.market.History;

/** Makes the plan for one candidate from its history up to the signal day. */
@FunctionalInterface
public interface Planner {

    /**
     * @param holdingDays the strategy rule's own time limit, or null for the horizon's default
     */
    PlanResult plan(History history, Horizon horizon, String rule, Integer holdingDays);
}
