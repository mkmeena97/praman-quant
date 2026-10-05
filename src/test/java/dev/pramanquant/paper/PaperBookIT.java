package dev.pramanquant.paper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import dev.pramanquant.money.Money;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class PaperBookIT {

    static final LocalDate DAY = LocalDate.of(2026, 10, 5);

    @Autowired PaperBook book;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("delete from paper_run");
        jdbc.update("delete from paper_pick");
        jdbc.update("delete from paper_account");
    }

    static IssuedPick pick(String symbol, long qty) {
        return new IssuedPick(DAY, symbol, qty, Money.of("101.50"), Money.of("90.00"), Money.of("120.25"), 60);
    }

    @Test
    void theFirstIssueOfADayStands() {
        PaperAccount a = new PaperAccount("main", "results", "results(hold=60, surprise=5)", "hold=60.0;surprise=5.0",
                Money.of("50000"), "Zerodha", DAY, "abc");
        book.open(a);
        assertThat(book.account("main")).contains(a);

        assertThat(book.issue("main", DAY, List.of(pick("AAA", 10)), "r", "abc")).isTrue();
        book.saveRun("main", DAY, "abc", "report");
        // A second run the same day, after something changed, must not rewrite what was issued
        assertThat(book.issue("main", DAY, List.of(pick("AAA", 99), pick("BBB", 5)), "r", "def")).isFalse();
        assertThat(book.picks("main")).containsExactly(pick("AAA", 10));
        assertThat(book.runDays("main")).containsExactly(DAY);
    }
}
