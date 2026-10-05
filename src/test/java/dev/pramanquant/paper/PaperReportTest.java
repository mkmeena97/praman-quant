package dev.pramanquant.paper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.backtest.ExitReason;
import dev.pramanquant.backtest.Trade;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaperReportTest {

    static final LocalDate MON = LocalDate.of(2026, 10, 5);
    static final LocalDate TUE = MON.plusDays(1);
    static final LocalDate WED = MON.plusDays(2);

    static Trade bought(String symbol, LocalDate signal, long qty) {
        TradePlan plan = new TradePlan(symbol, Horizon.SWING, "results", signal, Money.of("100"), Money.of("99"),
                Money.of("101"), Money.of("90"), Money.of("120"), 60, BigDecimal.ONE);
        Money p = Money.of("100");
        return new Trade(plan, signal.plusDays(1), qty, p, Money.of("10"), WED, qty, p, Money.ZERO, Money.ZERO,
                ExitReason.OPEN_AT_END, 2, Money.of("-10"), p, p);
    }

    static IssuedPick pick(String symbol, LocalDate signal, long qty) {
        return new IssuedPick(signal, symbol, qty, Money.of("101"), Money.of("90"), Money.of("120"), 60);
    }

    @Test
    void aReplayThatMatchesTheIssuedPicksIsClean() {
        var c = PaperReport.check(List.of(bought("AAA", MON, 10)),
                List.of(pick("AAA", MON, 10), pick("BBB", MON, 5)), WED, Set.of(MON, TUE));
        assertThat(c.clean()).isTrue();
        assertThat(c.filled()).isEqualTo(1);
        assertThat(c.notFilled()).isEqualTo(1);  // BBB opened above its limit
    }

    @Test
    void aPurchaseThatWasNeverIssuedIsFlagged() {
        var c = PaperReport.check(List.of(bought("AAA", MON, 10), bought("CCC", TUE, 3)),
                List.of(pick("AAA", MON, 12)), WED, Set.of(MON));
        assertThat(c.clean()).isFalse();
        assertThat(c.neverIssued()).hasSize(1);
        assertThat(c.neverIssued().get(0)).startsWith("CCC (decided 2026-10-06, a day the report was not run");
        assertThat(c.quantityDiffers()).hasSize(1);
        assertThat(c.quantityDiffers().get(0)).contains("issued 12 shares, replay 10");
    }

    @Test
    void weekdaysSkipWeekends() {
        assertThat(PaperReport.addWeekdays(LocalDate.of(2026, 10, 9), 1)).isEqualTo(LocalDate.of(2026, 10, 12));
        assertThat(PaperReport.addWeekdays(MON, 10)).isEqualTo(LocalDate.of(2026, 10, 19));
    }

    @Test
    void accountSettingsRoundTrip() {
        var v = dev.pramanquant.strategy.StrategyCatalog.defaults("results");
        PaperAccount a = new PaperAccount("main", "results", v.id(), PaperAccount.params(v), Money.of("50000"), "Zerodha",
                MON, "abc");
        assertThat(a.ruleVariant()).isEqualTo(v);
    }
}
