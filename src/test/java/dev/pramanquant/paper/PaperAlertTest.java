package dev.pramanquant.paper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.Horizon;
import dev.pramanquant.plan.TradePlan;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaperAlertTest {

    static final LocalDate TUE = LocalDate.of(2026, 10, 20);
    static final PaperReport.Check CLEAN = new PaperReport.Check(0, 0, List.of(), List.of());

    @Test
    void aPickInTheRoadmapsShortForm() {
        TradePlan plan = new TradePlan("KPITTECH", Horizon.SWING, "results", TUE, Money.of("1405"),
                Money.of("1398.2"), Money.of("1412.6"), Money.of("1351.4"), Money.of("1535"), 60, BigDecimal.TEN);
        String t = PaperAlert.text(PaperSnapshotTest.ACCOUNT, TUE,
                List.of(new BacktestResult.Order(plan, 7, Money.of("372.85"))), true, CLEAN);
        assertThat(t).isEqualTo("""
                Praman Quant, paper account 'main' (no real money)
                After the close of Tue 20 Oct, for the open of Wed 21 Oct unless that is a holiday:

                BUY 7 KPITTECH at the open, only if it opens between Rs 1,398.20 and Rs 1,412.60.
                Target Rs 1,535.00, stop Rs 1,351.40 (about Rs 372.85 lost if hit), else sell after 60 trading \
                days (about Wed 13 Jan).""");
    }

    @Test
    void noPicksALateRunAndAChangedReplayAreSaidPlainly() {
        String t = PaperAlert.text(PaperSnapshotTest.ACCOUNT, TUE, List.of(), false,
                new PaperReport.Check(0, 0, List.of(), List.of("AAA (decided 2026-10-19): bought but never issued")));
        assertThat(t).contains("TOO LATE: this ran after that open could start, so nothing is recorded.\nNo picks.");
        assertThat(t).endsWith("WARNING: the replay differs from what was written down earlier (1 trades). Open the"
                + " dashboard or the log.");
    }

    @Test
    void withoutTheEnvironmentVariablesNothingIsSent() {
        if (System.getenv("PRAMAN_TELEGRAM_TOKEN") == null) {
            assertThat(PaperAlert.send("test")).isFalse();
        }
    }
}
