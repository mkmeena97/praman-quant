/**
 * What a trade really costs: the broker's and the government's charges on each order, and the slippage
 * assumed between the reference price and the fill. Rates live in config/costs.yaml.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Costs")
package dev.pramanquant.costs;
