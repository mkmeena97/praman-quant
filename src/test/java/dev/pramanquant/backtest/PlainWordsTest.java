package dev.pramanquant.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlainWordsTest {

    static Trade trade(String symbol, int qty, String entry, String exit, String charges, ExitReason why, int days,
            String net) {
        LocalDate d = LocalDate.of(2016, 9, 30);
        TradePlan plan = new TradePlan(symbol, Horizon.SWING, "test", d, Money.of(entry), Money.of(entry),
                Money.of(entry).plus(Money.of("1")), Money.of(entry).minus(Money.of("40")),
                Money.of(entry).plus(Money.of("86")), 10, BigDecimal.TEN);
        // Slippage: entry filled 0.50 above the open, exit 0.50 below the reference
        return new Trade(plan, d.plusDays(3), qty, Money.of(entry), Money.of(charges), d.plusDays(13), qty,
                Money.of(exit), Money.ZERO, Money.ZERO, why, days, Money.of(net),
                Money.of(entry).minus(Money.of("0.50")), Money.of(exit).plus(Money.of("0.50")));
    }

    @Test
    void theTypicalPickIsTheMedianOfEachMeasure() {
        List<Trade> closed = List.of(
                trade("AAA", 10, "100.00", "110.00", "30.00", ExitReason.TARGET, 4, "60.00"),      // Rs 1,000
                trade("BBB", 10, "200.00", "190.00", "40.00", ExitReason.STOP, 8, "-150.00"),      // Rs 2,000
                trade("CCC", 10, "300.00", "300.00", "60.00", ExitReason.TIME_LIMIT, 11, "-70.00")); // Rs 3,000
        PlainWords.Typical t = PlainWords.typical(closed);
        assertThat(t.invested()).isEqualTo(Money.of("2000.00"));
        // charges + 10 shares x Rs 1 slippage: 40, 50, 70 -> median 50
        assertThat(t.friction()).isEqualTo(Money.of("50.00"));
        // 4.00%, 2.50%, 2.33% -> median 2.50%
        assertThat(t.frictionPct()).isEqualByComparingTo("2.50");
        assertThat(t.daysHeld()).isEqualTo(8);
        assertThat(PlainWords.example(closed).symbol()).isEqualTo("BBB");
    }

    @Test
    void onePickIsWrittenOutAsTheSystemWouldGiveIt() {
        Trade t = trade("TATACOMM", 5, "565.57", "650.71", "77.45", ExitReason.TARGET, 7, "348.25");
        assertThat(PlainWords.example(t)).isEqualTo("TATACOMM, decided after the close on 2016-09-30: buy 5 shares"
                + " the next morning if the price is at most Rs 566.57; sell at Rs 651.57 (target) or Rs 525.57 (stop),"
                + " otherwise after 10 trading days. What happened: bought at Rs 565.57 on 2016-10-03; it reached the"
                + " target, sold at Rs 650.71 on 2016-10-13; result after all charges +Rs 348.25.");
    }
}
