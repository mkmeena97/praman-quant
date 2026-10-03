package dev.pramanquant.strategy;

import dev.pramanquant.plan.Horizon;

/**
 * A buy candidate proposed at a day's close.
 *
 * @param holdingDays the rule's own time limit in trading days, or null for the horizon's default
 * @param score higher is better; candidates are taken in descending score order
 */
public record Signal(String symbol, Horizon horizon, String rule, Integer holdingDays, double score) {}
