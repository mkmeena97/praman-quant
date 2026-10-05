package dev.pramanquant.paper;

import dev.pramanquant.money.Money;
import java.time.LocalDate;

/** A pick as it was written down when issued. */
record IssuedPick(LocalDate signalDate, String symbol, long quantity, Money entryHigh, Money stop, Money target,
        int holdDays) {}
