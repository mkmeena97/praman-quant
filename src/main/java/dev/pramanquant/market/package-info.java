/**
 * Daily market data as the engine and the strategies see it. {@link dev.pramanquant.market.MarketView} is the
 * point-in-time view: it is built for one day and cannot return anything dated after that day, so a strategy
 * cannot look ahead even by mistake.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Market")
package dev.pramanquant.market;
