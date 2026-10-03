package dev.pramanquant.backtest;

import dev.pramanquant.money.Money;
import java.time.LocalDate;

/** The period to simulate and the starting cash. */
public record BacktestSettings(LocalDate from, LocalDate to, Money capital) {

    public BacktestSettings {
        if (from.isAfter(to) || capital.compareTo(Money.ZERO) <= 0) {
            throw new IllegalArgumentException("need from <= to and positive capital");
        }
    }
}
