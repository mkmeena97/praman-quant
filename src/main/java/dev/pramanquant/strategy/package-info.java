/**
 * Strategies propose candidates from the point-in-time market view. They never size or place trades: the plan
 * and risk modules decide whether and how much.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Strategy")
package dev.pramanquant.strategy;
