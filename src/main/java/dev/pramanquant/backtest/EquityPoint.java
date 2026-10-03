package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.time.LocalDate;

/** The account at one day's close: cash plus open positions at their closing prices. */
public record EquityPoint(LocalDate date, Money cash, Money holdings, Money equity, int positions) {}
