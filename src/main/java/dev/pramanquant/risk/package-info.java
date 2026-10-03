/**
 * Position sizing under the risk limits in config/risk.yaml. It can only shrink or reject a trade, never enlarge
 * it, and every loss figure includes the full cost of buying and selling.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Risk")
package dev.pramanquant.risk;
